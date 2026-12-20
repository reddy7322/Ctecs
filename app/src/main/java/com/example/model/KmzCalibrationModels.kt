package com.example.model

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

enum class KmzCalibrationCoverageStatus(val shortLabel: String, val detailLabel: String) {
    NOT_CALIBRATED("No calibration", "Using original KMZ/KML chainage"),
    ACTIVE_WITHIN_RANGE("Active • within 2.5 km coverage", "Calibration offset applied within ±2,500 m (5 km total) along alignment"),
    OUTSIDE_2KM_RANGE("Outside 2.5 km range", "Beyond ±2,500 m from reference — using original KMZ/KML chainage"),
    ALIGNMENT_MISMATCH("Alignment changed", "Active KMZ/KML alignment changed — recalibrate or reset"),
    GPS_UNAVAILABLE("Waiting for GPS", "Waiting for valid GPS location on alignment")
}

/**
 * Authoritative live dynamic calibration status displayed across calibration panels and HUDs.
 */
enum class CalibrationDynamicStatus(val label: String, val detailLabel: String) {
    WAITING_FOR_GPS("WAITING FOR GPS", "Waiting for valid GPS location on alignment"),
    MATCHED("MATCHED", "Matched to alignment — no verified calibration covers this location"),
    WITHIN_RANGE("WITHIN RANGE", "Verified calibration active within ±2.5 km coverage"),
    APPROACHING_NEXT_RANGE("APPROACHING NEXT RANGE", "Approaching next verified calibration range"),
    NEXT_RANGE_ACTIVE("NEXT RANGE ACTIVE", "Automatically shifted to next verified calibration range"),
    OUTSIDE_VERIFIED_RANGE("OUTSIDE VERIFIED RANGE", "Outside verified range — using original KMZ chainage")
}

/**
 * Verification state of a calibration reference.
 * Only VERIFIED calibrations may be automatically activated with forced first priority.
 */
enum class CalibrationVerificationStatus(val label: String) {
    VERIFIED("Verified"),
    UNVERIFIED("Unverified"),
    NEEDS_REVIEW("Needs Review")
}

/**
 * Selection mode for the Smart Calibration Quick Switch.
 */
enum class CalibrationSelectionMode(val label: String) {
    AUTOMATIC("Automatic (GPS)"),
    MANUAL("Manual Override")
}

/**
 * Origin of a calibration record (local session entry vs permanently embedded inside KML/KMZ).
 */
enum class CalibrationSourceOrigin(val label: String) {
    LOCAL("Local"),
    KML_KMZ_EMBEDDED("Saved in KML/KMZ")
}

/**
 * Result of validating an imported or embedded KML/KMZ calibration before activation.
 */
data class CalibrationValidationOutcome(
    val isValid: Boolean,
    val requiresManualReview: Boolean = false,
    val reason: String,
    val resolvedAlignmentId: String? = null,
    val resolvedAnchorDistanceMetres: Double? = null
)

/**
 * Notice shown when a previously calibrated KML/KMZ is opened on a future visit
 * and its embedded verified calibration is automatically applied.
 */
data class SavedCalibrationAutoReuseNotice(
    val calibrationId: String,
    val calibrationCode: String,
    val startChainageFormatted: String,
    val endChainageFormatted: String,
    val referenceChainageFormatted: String,
    val title: String = "Saved Calibration Detected",
    val subtitle: String = "Automatically Applied",
    val detectedAtMs: Long = System.currentTimeMillis()
) {
    val rangeSummary: String
        get() = "$calibrationCode | $startChainageFormatted – $endChainageFormatted"
}

/**
 * Authoritative navigation summary synchronized across Camera mini-map, Survey mini-map,
 * Quick Calibration Switch, and Alignment Track visualization.
 */
data class SmartCalibrationNavSummary(
    val activeCalibration: KmzManualCalibration? = null,
    val previousCalibration: KmzManualCalibration? = null,
    val nextCalibration: KmzManualCalibration? = null,
    val upcomingCalibration: KmzManualCalibration? = null,
    val allRouteCalibrations: List<KmzManualCalibration> = emptyList(),
    val selectionMode: CalibrationSelectionMode = CalibrationSelectionMode.AUTOMATIC,
    val manualSelectedCalibrationId: String? = null,
    val coverageProgressFraction: Float = 0f,
    val isSmartCalibrationActive: Boolean = false,
    val currentChainageFormatted: String = "--+---",
    val activeStatusBanner: String = "NO CALIBRATION",
    val isReusedFromKmlKmz: Boolean = false,
    val distanceFromActiveAnchorMetres: Double? = null,
    val coverageStatus: KmzCalibrationCoverageStatus = KmzCalibrationCoverageStatus.NOT_CALIBRATED,
    val dynamicStatus: CalibrationDynamicStatus = CalibrationDynamicStatus.WAITING_FOR_GPS,
    val remainingCoverageMetres: Double? = null,
    val distanceToNextRangeMetres: Double? = null,
    val originalChainageFormatted: String = "--+---",
    val gpsAccuracyMetres: Float? = null,
    val isGpsTemporarilyLostPreserved: Boolean = false
)

/**
 * Classification of perpendicular GPS position relative to the selected KMZ/KML road centerline's
 * local alignment direction.
 */
enum class CenterlineOffsetZone(
    val positionLabel: String,
    val shortBadgeLabel: String
) {
    LEFT("Left of centerline", "LEFT"),
    RIGHT("Right of centerline", "RIGHT"),
    ON_LINE("Near centerline", "ON LINE"),
    OUTSIDE("Outside matching range", "OUTSIDE")
}

/**
 * Perpendicular GPS lateral offset relative to the selected KMZ/KML road centerline.
 *
 * Sign convention:
 * - [signedLateralOffsetMetres] > 0.0 -> LEFT of local alignment direction
 * - [signedLateralOffsetMetres] < 0.0 -> RIGHT of local alignment direction
 * - [signedLateralOffsetMetres] == 0.0 -> ON LINE or OUTSIDE
 */
data class ParallelCenterlineOffset(
    val zone: CenterlineOffsetZone,
    val perpendicularDistanceMetres: Double,
    val signedLateralOffsetMetres: Double,
    val localTangentBearingDegrees: Double = 0.0,
    val projectedPoint: GeoPoint? = null,
    val gpsPoint: GeoPoint? = null,
    val matchedAlignmentId: String = "",
    val matchedAlignmentName: String = ""
) {
    val isLeft: Boolean get() = zone == CenterlineOffsetZone.LEFT
    val isRight: Boolean get() = zone == CenterlineOffsetZone.RIGHT
    val isOnCenterline: Boolean get() = zone == CenterlineOffsetZone.ON_LINE
    val isOutsideMatchingRange: Boolean get() = zone == CenterlineOffsetZone.OUTSIDE

    /**
     * Formats lateral offset exactly as required:
     * - Left of centerline -> "L 4.2 m"
     * - Right of centerline -> "R 6.5 m"
     * - Near centerline -> "ON LINE"
     * - Outside matching range -> "OUTSIDE"
     */
    val formattedBadge: String
        get() = formatLateralOffsetBadge(zone, perpendicularDistanceMetres)

    val formattedPositionLabel: String
        get() = zone.positionLabel

    val formattedSummary: String
        get() = "${zone.positionLabel} • $formattedBadge"

    companion object {
        const val ON_CENTERLINE_THRESHOLD_METRES = 0.5
        const val MAX_RELIABLE_MATCH_RANGE_METRES = 100.0

        fun formatLateralOffsetBadge(
            zone: CenterlineOffsetZone,
            perpendicularDistanceMetres: Double
        ): String {
            val cleanDist = if (perpendicularDistanceMetres.isFinite() && perpendicularDistanceMetres >= 0.0) {
                perpendicularDistanceMetres
            } else 0.0
            return when (zone) {
                CenterlineOffsetZone.LEFT -> String.format(Locale.US, "L %.1f m", cleanDist)
                CenterlineOffsetZone.RIGHT -> String.format(Locale.US, "R %.1f m", cleanDist)
                CenterlineOffsetZone.ON_LINE -> "ON LINE"
                CenterlineOffsetZone.OUTSIDE -> "OUTSIDE"
            }
        }

        fun formatSignedLateralOffset(
            signedOffsetMetres: Double,
            zoneOverride: CenterlineOffsetZone? = null
        ): String {
            if (!signedOffsetMetres.isFinite()) return "OUTSIDE"
            val absDist = abs(signedOffsetMetres)
            val resolvedZone = zoneOverride ?: when {
                absDist > MAX_RELIABLE_MATCH_RANGE_METRES -> CenterlineOffsetZone.OUTSIDE
                absDist <= ON_CENTERLINE_THRESHOLD_METRES -> CenterlineOffsetZone.ON_LINE
                signedOffsetMetres > 0.0 -> CenterlineOffsetZone.LEFT
                else -> CenterlineOffsetZone.RIGHT
            }
            return formatLateralOffsetBadge(resolvedZone, absDist)
        }

        fun outside(
            gpsPoint: GeoPoint? = null,
            perpendicularDistanceMetres: Double = Double.POSITIVE_INFINITY
        ) = ParallelCenterlineOffset(
            zone = CenterlineOffsetZone.OUTSIDE,
            perpendicularDistanceMetres = if (perpendicularDistanceMetres.isFinite()) perpendicularDistanceMetres else 0.0,
            signedLateralOffsetMetres = 0.0,
            localTangentBearingDegrees = 0.0,
            projectedPoint = null,
            gpsPoint = gpsPoint
        )
    }
}

/**
 * Status of an individual calibration reference record in the Smart Calibration Chainage List.
 */
enum class KmzCalibrationRecordStatus(val label: String) {
    ACTIVE("Active"),
    INACTIVE("Inactive"),
    OUTSIDE_COVERAGE("Outside Coverage"),
    INVALID("Invalid")
}

/**
 * Preserved snapshot of a calibration reference before an Edit operation.
 */
data class KmzCalibrationEditHistoryEntry(
    val previousManualReferenceMetres: Long,
    val previousOriginalKmzMetres: Long,
    val previousOffsetMetres: Long,
    val previousAnchorDistanceAlongMetres: Double,
    val previousAnchorLatitude: Double? = null,
    val previousAnchorLongitude: Double? = null,
    val previousGpsAccuracyMetres: Float = 3.5f,
    val previousSignedLateralOffsetMetres: Double = 0.0,
    val editedAtMs: Long = System.currentTimeMillis()
) {
    val previousManualReferenceChainage: Chainage
        get() = Chainage(previousManualReferenceMetres)

    val previousOriginalKmzChainage: Chainage
        get() = Chainage(previousOriginalKmzMetres)

    val formattedPreviousOffset: String
        get() = if (previousOffsetMetres >= 0L) "+${previousOffsetMetres} m" else "${previousOffsetMetres} m"

    fun toJson(): JSONObject = JSONObject().apply {
        put("previousManualReferenceMetres", previousManualReferenceMetres)
        put("previousOriginalKmzMetres", previousOriginalKmzMetres)
        put("previousOffsetMetres", previousOffsetMetres)
        put("previousAnchorDistanceAlongMetres", previousAnchorDistanceAlongMetres)
        if (previousAnchorLatitude != null) put("previousAnchorLatitude", previousAnchorLatitude)
        if (previousAnchorLongitude != null) put("previousAnchorLongitude", previousAnchorLongitude)
        put("previousGpsAccuracyMetres", previousGpsAccuracyMetres.toDouble())
        put("previousSignedLateralOffsetMetres", previousSignedLateralOffsetMetres)
        put("editedAtMs", editedAtMs)
    }

    companion object {
        fun fromJson(obj: JSONObject): KmzCalibrationEditHistoryEntry? {
            if (!obj.has("previousManualReferenceMetres") || !obj.has("previousOriginalKmzMetres")) return null
            val lat = if (obj.has("previousAnchorLatitude") && !obj.isNull("previousAnchorLatitude")) {
                obj.optDouble("previousAnchorLatitude").takeIf { it.isFinite() }
            } else null
            val lng = if (obj.has("previousAnchorLongitude") && !obj.isNull("previousAnchorLongitude")) {
                obj.optDouble("previousAnchorLongitude").takeIf { it.isFinite() }
            } else null
            return KmzCalibrationEditHistoryEntry(
                previousManualReferenceMetres = obj.optLong("previousManualReferenceMetres", 0L),
                previousOriginalKmzMetres = obj.optLong("previousOriginalKmzMetres", 0L),
                previousOffsetMetres = obj.optLong("previousOffsetMetres", 0L),
                previousAnchorDistanceAlongMetres = obj.optDouble("previousAnchorDistanceAlongMetres", 0.0),
                previousAnchorLatitude = lat,
                previousAnchorLongitude = lng,
                previousGpsAccuracyMetres = obj.optDouble("previousGpsAccuracyMetres", 3.5).toFloat(),
                previousSignedLateralOffsetMetres = obj.optDouble("previousSignedLateralOffsetMetres", 0.0),
                editedAtMs = obj.optLong("editedAtMs", System.currentTimeMillis())
            )
        }
    }
}

/**
 * Smart Chainage Correction Calibration bound strictly to one KMZ/KML route and alignment.
 *
 * Core Formulas & Coverage:
 * - offsetMetres = manualReferenceMetres - originalKmzMetres
 * - Default Smart Coverage = 2,500 m before + 2,500 m after reference (5 KM total)
 *   - Start = Reference Chainage - 2,500 m (editable)
 *   - End   = Reference Chainage + 2,500 m (editable)
 * - correctedChainageMetres = originalKmzMetresAtCurrentPos + offsetMetres (within active coverage)
 */
data class KmzManualCalibration(
    val routeId: String,
    val routeFileName: String = "",
    val alignmentId: String = "",
    val alignmentName: String = "",
    val alignmentFingerprint: String = "",
    val originalKmzMetres: Long,
    val manualReferenceMetres: Long,
    val anchorDistanceAlongMetres: Double,
    val anchorLatitude: Double? = null,
    val anchorLongitude: Double? = null,
    val coverageRadiusMetres: Double = DEFAULT_COVERAGE_RADIUS_METRES,
    val updatedAtMs: Long = System.currentTimeMillis(),
    val id: String = buildCalibrationId(routeId, alignmentId, originalKmzMetres),
    val gpsAccuracyAtCalibrationMetres: Float = 3.5f,
    val signedLateralOffsetMetres: Double = 0.0,
    val centerlineOffsetZone: CenterlineOffsetZone = resolveZoneFromSignedOffset(signedLateralOffsetMetres),
    val createdAtMs: Long = updatedAtMs,
    val isEnabled: Boolean = true,
    val editHistory: List<KmzCalibrationEditHistoryEntry> = emptyList(),
    val calibrationCode: String = "",
    val projectId: String = "",
    val highwayId: String = "",
    val laneOrDirection: String = "",
    val coverageBeforeMetres: Double = coverageRadiusMetres,
    val coverageAfterMetres: Double = coverageRadiusMetres,
    val startChainageMetres: Long = (manualReferenceMetres - coverageBeforeMetres.roundToLong()).coerceAtLeast(0L),
    val endChainageMetres: Long = manualReferenceMetres + coverageAfterMetres.roundToLong(),
    val verificationStatus: CalibrationVerificationStatus = CalibrationVerificationStatus.VERIFIED,
    val isManuallyAdjusted: Boolean = false,
    val manuallyAdjustedFields: Set<String> = emptySet(),
    val metadataVersion: Int = CURRENT_METADATA_VERSION,
    val crs: String = DEFAULT_CRS,
    val units: String = DEFAULT_UNITS,
    val appendedToKmlKmz: Boolean = false,
    val sourceOrigin: CalibrationSourceOrigin = CalibrationSourceOrigin.LOCAL,
    val originalKmzMillimetres: Long = originalKmzMetres * Chainage.MILLIMETRES_PER_METRE,
    val manualReferenceMillimetres: Long = manualReferenceMetres * Chainage.MILLIMETRES_PER_METRE,
    val isFromProjectConsolidation: Boolean = false
) {
    val displayCode: String
        get() = calibrationCode.trim().ifEmpty { "CAL-01" }

    val isVerified: Boolean
        get() = verificationStatus == CalibrationVerificationStatus.VERIFIED

    val offsetMillimetres: Long
        get() = manualReferenceMillimetres - originalKmzMillimetres

    val offsetMetres: Long
        get() = Chainage.millimetresToRoundedMetres(offsetMillimetres)

    val originalKmzChainage: Chainage
        get() = Chainage(originalKmzMetres)

    val manualReferenceChainage: Chainage
        get() = Chainage(manualReferenceMetres)

    val startChainage: Chainage
        get() = Chainage(startChainageMetres)

    val endChainage: Chainage
        get() = Chainage(endChainageMetres)

    /**
     * Direction-safe lower bound (metres) of the user-selected calibration range.
     */
    val normalizedStartChainageMetres: Long
        get() = minOf(startChainageMetres, endChainageMetres)

    /**
     * Direction-safe upper bound (metres) of the user-selected calibration range.
     */
    val normalizedEndChainageMetres: Long
        get() = maxOf(startChainageMetres, endChainageMetres)

    val normalizedStartChainageMillimetres: Long
        get() = normalizedStartChainageMetres * Chainage.MILLIMETRES_PER_METRE

    val normalizedEndChainageMillimetres: Long
        get() = normalizedEndChainageMetres * Chainage.MILLIMETRES_PER_METRE

    /**
     * Authoritative, direction-safe original-chainage eligibility check.
     * Always evaluates against the ORIGINAL uncorrected chainage (never an already-corrected value),
     * inclusive at both boundaries and strictly prohibited beyond either boundary.
     */
    fun isWithinOriginalChainageRangeMillimetres(originalChainageMillimetres: Long): Boolean {
        return originalChainageMillimetres in normalizedStartChainageMillimetres..normalizedEndChainageMillimetres
    }

    fun isWithinOriginalChainageRange(originalChainageMetres: Long): Boolean {
        return originalChainageMetres in normalizedStartChainageMetres..normalizedEndChainageMetres
    }

    val formattedOriginalKmz: String
        get() = Chainage.formatStandardFromMillimetres(originalKmzMillimetres)

    val formattedManualReference: String
        get() = Chainage.formatStandardFromMillimetres(manualReferenceMillimetres)

    val formattedOffset: String
        get() = Chainage.formatOffsetMetresStandard(offsetMillimetres)

    val totalCoverageMetres: Double
        get() = (coverageBeforeMetres.coerceAtLeast(0.0) + coverageAfterMetres.coerceAtLeast(0.0))

    val formattedGpsAccuracy: String
        get() = String.format(Locale.US, "±%.1f m", gpsAccuracyAtCalibrationMetres.coerceAtLeast(0.1f))

    val formattedLateralOffset: String
        get() = ParallelCenterlineOffset.formatSignedLateralOffset(
            signedOffsetMetres = signedLateralOffsetMetres,
            zoneOverride = centerlineOffsetZone
        )

    val formattedBoundarySpan: String
        get() = "${startChainage.format()} – ${endChainage.format()}"

    val formattedCoverageRange: String
        get() {
            val totalKm = totalCoverageMetres / 1000.0
            val isSymmetric = abs(coverageBeforeMetres - coverageAfterMetres) < 1.0
            return if (isSymmetric) {
                val kmEachDir = coverageBeforeMetres / 1000.0
                String.format(
                    Locale.US,
                    "±%.1f km (%s – %s)",
                    kmEachDir,
                    startChainage.format(),
                    endChainage.format()
                )
            } else {
                String.format(
                    Locale.US,
                    "%.1f km (%s – %s)",
                    totalKm,
                    startChainage.format(),
                    endChainage.format()
                )
            }
        }

    /**
     * Checks whether [currentDistanceAlongMetres] falls within this calibration's active coverage window
     * (`-coverageBeforeMetres .. +coverageAfterMetres` around [anchorDistanceAlongMetres] along the alignment).
     * For decreasing alignments, start chainage (lower chainage) sits at higher alignment distance and
     * end chainage (higher chainage) sits at lower alignment distance.
     */
    fun isWithinCoverage(
        currentDistanceAlongMetres: Double,
        isDecreasingAlignment: Boolean = false
    ): Boolean = isWithinCoverageAtAnchor(
        currentDistanceAlongMetres = currentDistanceAlongMetres,
        effectiveAnchorDistanceAlongMetres = anchorDistanceAlongMetres,
        isDecreasingAlignment = isDecreasingAlignment,
        boundaryHysteresisMetres = 0.0
    )

    /**
     * Inclusive centreline-distance coverage check around [effectiveAnchorDistanceAlongMetres],
     * with optional small [boundaryHysteresisMetres] to damp GPS noise when already active.
     */
    fun isWithinCoverageAtAnchor(
        currentDistanceAlongMetres: Double,
        effectiveAnchorDistanceAlongMetres: Double,
        isDecreasingAlignment: Boolean = false,
        boundaryHysteresisMetres: Double = 0.0
    ): Boolean {
        if (!currentDistanceAlongMetres.isFinite() || !effectiveAnchorDistanceAlongMetres.isFinite()) return false
        val beforeM = coverageBeforeMetres.takeIf { it.isFinite() && it > 0.0 } ?: coverageRadiusMetres
        val afterM = coverageAfterMetres.takeIf { it.isFinite() && it > 0.0 } ?: coverageRadiusMetres
        val tol = COVERAGE_BOUNDARY_EPSILON_METRES + boundaryHysteresisMetres.coerceAtLeast(0.0)
        val delta = currentDistanceAlongMetres - effectiveAnchorDistanceAlongMetres
        return if (!isDecreasingAlignment) {
            delta >= -(beforeM + tol) && delta <= (afterM + tol)
        } else {
            delta >= -(afterM + tol) && delta <= (beforeM + tol)
        }
    }

    /**
     * Remaining coverage (in metres along centreline) from [currentDistanceAlongMetres] to the
     * nearest exit boundary on the side the vehicle currently occupies (or along [isTravelDecreasing] if provided).
     */
    fun computeRemainingCoverageMetres(
        currentDistanceAlongMetres: Double,
        effectiveAnchorDistanceAlongMetres: Double = anchorDistanceAlongMetres,
        isDecreasingAlignment: Boolean = false
    ): Double {
        if (!currentDistanceAlongMetres.isFinite() || !effectiveAnchorDistanceAlongMetres.isFinite()) return 0.0
        val beforeM = coverageBeforeMetres.takeIf { it.isFinite() && it > 0.0 } ?: coverageRadiusMetres
        val afterM = coverageAfterMetres.takeIf { it.isFinite() && it > 0.0 } ?: coverageRadiusMetres
        val delta = currentDistanceAlongMetres - effectiveAnchorDistanceAlongMetres
        val sideLimit = if (!isDecreasingAlignment) {
            if (delta < 0.0) beforeM else afterM
        } else {
            if (delta < 0.0) afterM else beforeM
        }
        return (sideLimit - abs(delta)).coerceAtLeast(0.0)
    }

    /**
     * Normalized progress (0.0 at Start boundary -> 0.5 at Reference -> 1.0 at End boundary).
     */
    fun computeCoverageProgress(
        currentDistanceAlongMetres: Double,
        isDecreasingAlignment: Boolean = false,
        effectiveAnchorDistanceAlongMetres: Double = anchorDistanceAlongMetres
    ): Float {
        if (!currentDistanceAlongMetres.isFinite() || !effectiveAnchorDistanceAlongMetres.isFinite()) return 0.5f
        val beforeM = coverageBeforeMetres.takeIf { it.isFinite() && it > 0.0 } ?: coverageRadiusMetres
        val afterM = coverageAfterMetres.takeIf { it.isFinite() && it > 0.0 } ?: coverageRadiusMetres
        val total = (beforeM + afterM).coerceAtLeast(1.0)
        val delta = currentDistanceAlongMetres - effectiveAnchorDistanceAlongMetres
        val signedFromStart = if (!isDecreasingAlignment) {
            delta + beforeM
        } else {
            beforeM - delta
        }
        return (signedFromStart / total).toFloat().coerceIn(0f, 1f)
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("calibrationCode", displayCode)
        put("routeId", routeId)
        put("routeFileName", routeFileName)
        put("alignmentId", alignmentId)
        put("alignmentName", alignmentName)
        put("alignmentFingerprint", alignmentFingerprint)
        put("projectId", projectId)
        put("highwayId", highwayId)
        put("laneOrDirection", laneOrDirection)
        put("originalKmzMetres", originalKmzMetres)
        put("manualReferenceMetres", manualReferenceMetres)
        put("originalKmzMillimetres", originalKmzMillimetres)
        put("manualReferenceMillimetres", manualReferenceMillimetres)
        put("anchorDistanceAlongMetres", anchorDistanceAlongMetres)
        if (anchorLatitude != null) put("anchorLatitude", anchorLatitude)
        if (anchorLongitude != null) put("anchorLongitude", anchorLongitude)
        put("coverageRadiusMetres", coverageRadiusMetres)
        put("coverageBeforeMetres", coverageBeforeMetres)
        put("coverageAfterMetres", coverageAfterMetres)
        put("startChainageMetres", startChainageMetres)
        put("endChainageMetres", endChainageMetres)
        put("verificationStatus", verificationStatus.name)
        put("isManuallyAdjusted", isManuallyAdjusted)
        if (manuallyAdjustedFields.isNotEmpty()) {
            val fieldsArr = JSONArray()
            manuallyAdjustedFields.forEach { fieldsArr.put(it) }
            put("manuallyAdjustedFields", fieldsArr)
        }
        put("metadataVersion", metadataVersion)
        put("crs", crs)
        put("units", units)
        put("appendedToKmlKmz", appendedToKmlKmz)
        put("sourceOrigin", sourceOrigin.name)
        if (isFromProjectConsolidation) put("isFromProjectConsolidation", true)
        put("updatedAtMs", updatedAtMs)
        put("createdAtMs", createdAtMs)
        put("gpsAccuracyAtCalibrationMetres", gpsAccuracyAtCalibrationMetres.toDouble())
        put("signedLateralOffsetMetres", signedLateralOffsetMetres)
        put("centerlineOffsetZone", centerlineOffsetZone.name)
        put("isEnabled", isEnabled)
        if (editHistory.isNotEmpty()) {
            val arr = JSONArray()
            editHistory.forEach { arr.put(it.toJson()) }
            put("editHistory", arr)
        }
    }

    companion object {
        const val DEFAULT_COVERAGE_RADIUS_METRES = 2500.0
        const val COVERAGE_BOUNDARY_EPSILON_METRES = 0.05
        const val CURRENT_METADATA_VERSION = 1
        const val DEFAULT_CRS = "EPSG:4326"
        const val DEFAULT_UNITS = "metres"

        fun buildCalibrationId(
            routeId: String,
            alignmentId: String?,
            originalKmzMetres: Long
        ): String {
            val cleanRoute = routeId.trim()
            val cleanAlign = alignmentId?.trim().takeIf { !it.isNullOrEmpty() } ?: cleanRoute
            return "$cleanRoute::$cleanAlign::$originalKmzMetres"
        }

        fun resolveZoneFromSignedOffset(signedLateralOffsetMetres: Double): CenterlineOffsetZone {
            if (!signedLateralOffsetMetres.isFinite()) return CenterlineOffsetZone.OUTSIDE
            val absDist = abs(signedLateralOffsetMetres)
            return when {
                absDist > ParallelCenterlineOffset.MAX_RELIABLE_MATCH_RANGE_METRES -> CenterlineOffsetZone.OUTSIDE
                absDist <= ParallelCenterlineOffset.ON_CENTERLINE_THRESHOLD_METRES -> CenterlineOffsetZone.ON_LINE
                signedLateralOffsetMetres > 0.0 -> CenterlineOffsetZone.LEFT
                else -> CenterlineOffsetZone.RIGHT
            }
        }

        fun fromJson(obj: JSONObject): KmzManualCalibration? {
            val routeId = obj.optString("routeId", "").trim()
            if (routeId.isEmpty()) return null
            if (!obj.has("originalKmzMetres") || !obj.has("manualReferenceMetres")) return null
            val anchorLat = if (obj.has("anchorLatitude") && !obj.isNull("anchorLatitude")) {
                obj.optDouble("anchorLatitude").takeIf { it.isFinite() }
            } else null
            val anchorLng = if (obj.has("anchorLongitude") && !obj.isNull("anchorLongitude")) {
                obj.optDouble("anchorLongitude").takeIf { it.isFinite() }
            } else null
            val anchorDist = obj.optDouble("anchorDistanceAlongMetres", 0.0).let {
                if (it.isFinite() && it >= 0.0) it else 0.0
            }
            val rawRadius = obj.optDouble("coverageRadiusMetres", DEFAULT_COVERAGE_RADIUS_METRES).let {
                if (it.isFinite() && it > 0.0) it else DEFAULT_COVERAGE_RADIUS_METRES
            }
            val rawCoverageBefore = obj.optDouble("coverageBeforeMetres", rawRadius).let {
                if (it.isFinite() && it > 0.0) it else rawRadius
            }
            val rawCoverageAfter = obj.optDouble("coverageAfterMetres", rawRadius).let {
                if (it.isFinite() && it > 0.0) it else rawRadius
            }
            val origMetres = obj.optLong("originalKmzMetres", 0L)
            val manualRefMetres = obj.optLong("manualReferenceMetres", 0L)
            val origMillimetres = if (obj.has("originalKmzMillimetres") && !obj.isNull("originalKmzMillimetres")) {
                obj.optLong("originalKmzMillimetres", origMetres * Chainage.MILLIMETRES_PER_METRE)
            } else {
                origMetres * Chainage.MILLIMETRES_PER_METRE
            }
            val manualRefMillimetres = if (obj.has("manualReferenceMillimetres") && !obj.isNull("manualReferenceMillimetres")) {
                obj.optLong("manualReferenceMillimetres", manualRefMetres * Chainage.MILLIMETRES_PER_METRE)
            } else {
                manualRefMetres * Chainage.MILLIMETRES_PER_METRE
            }
            val adjustedFields = mutableSetOf<String>()
            val adjustedArr = obj.optJSONArray("manuallyAdjustedFields")
            if (adjustedArr != null) {
                for (i in 0 until adjustedArr.length()) {
                    val f = adjustedArr.optString(i, "").trim()
                    if (f.isNotEmpty()) adjustedFields.add(f)
                }
            }
            val isManuallyAdjusted = obj.optBoolean("isManuallyAdjusted", false)
            val hasCustomBounds = isManuallyAdjusted ||
                "startChainage" in adjustedFields ||
                "endChainage" in adjustedFields
            // Automatically upgrade legacy non-custom 2.0 km default records to the standard ±2.5 km (5 km total) coverage
            val isLegacyDefault2Km = !hasCustomBounds &&
                abs(rawRadius - 2000.0) < 1.0 &&
                abs(rawCoverageBefore - 2000.0) < 1.0 &&
                abs(rawCoverageAfter - 2000.0) < 1.0
            val radius = if (isLegacyDefault2Km) DEFAULT_COVERAGE_RADIUS_METRES else rawRadius
            val coverageBefore = if (isLegacyDefault2Km) DEFAULT_COVERAGE_RADIUS_METRES else rawCoverageBefore
            val coverageAfter = if (isLegacyDefault2Km) DEFAULT_COVERAGE_RADIUS_METRES else rawCoverageAfter

            val startCh = if (!isLegacyDefault2Km && obj.has("startChainageMetres") && !obj.isNull("startChainageMetres")) {
                obj.optLong("startChainageMetres", (manualRefMetres - coverageBefore.roundToLong()).coerceAtLeast(0L))
            } else {
                (manualRefMetres - coverageBefore.roundToLong()).coerceAtLeast(0L)
            }
            val endCh = if (!isLegacyDefault2Km && obj.has("endChainageMetres") && !obj.isNull("endChainageMetres")) {
                obj.optLong("endChainageMetres", manualRefMetres + coverageAfter.roundToLong())
            } else {
                manualRefMetres + coverageAfter.roundToLong()
            }
            val alignId = obj.optString("alignmentId", "")
            val rawId = obj.optString("id", "").trim().ifEmpty {
                buildCalibrationId(routeId, alignId, origMetres)
            }
            val gpsAcc = obj.optDouble("gpsAccuracyAtCalibrationMetres", 3.5).let {
                if (it.isFinite() && it > 0.0) it.toFloat() else 3.5f
            }
            val signedLateral = obj.optDouble("signedLateralOffsetMetres", 0.0).let {
                if (it.isFinite()) it else 0.0
            }
            val zoneName = obj.optString("centerlineOffsetZone", "")
            val resolvedZone = try {
                if (zoneName.isNotBlank()) CenterlineOffsetZone.valueOf(zoneName)
                else resolveZoneFromSignedOffset(signedLateral)
            } catch (_: Exception) {
                resolveZoneFromSignedOffset(signedLateral)
            }
            val verificationName = obj.optString("verificationStatus", "")
            val resolvedVerification = try {
                if (verificationName.isNotBlank()) CalibrationVerificationStatus.valueOf(verificationName)
                else CalibrationVerificationStatus.VERIFIED
            } catch (_: Exception) {
                CalibrationVerificationStatus.VERIFIED
            }
            val sourceOriginName = obj.optString("sourceOrigin", "")
            val resolvedOrigin = try {
                if (sourceOriginName.isNotBlank()) CalibrationSourceOrigin.valueOf(sourceOriginName)
                else CalibrationSourceOrigin.LOCAL
            } catch (_: Exception) {
                CalibrationSourceOrigin.LOCAL
            }
            val updatedAt = obj.optLong("updatedAtMs", System.currentTimeMillis())
            val createdAt = obj.optLong("createdAtMs", updatedAt)
            val isEnabled = obj.optBoolean("isEnabled", true)

            val historyList = mutableListOf<KmzCalibrationEditHistoryEntry>()
            val historyArr = obj.optJSONArray("editHistory")
            if (historyArr != null) {
                for (i in 0 until historyArr.length()) {
                    val hObj = historyArr.optJSONObject(i) ?: continue
                    KmzCalibrationEditHistoryEntry.fromJson(hObj)?.let { historyList.add(it) }
                }
            }

            return KmzManualCalibration(
                id = rawId,
                routeId = routeId,
                routeFileName = obj.optString("routeFileName", ""),
                alignmentId = alignId,
                alignmentName = obj.optString("alignmentName", ""),
                alignmentFingerprint = obj.optString("alignmentFingerprint", ""),
                originalKmzMetres = origMetres,
                manualReferenceMetres = manualRefMetres,
                anchorDistanceAlongMetres = anchorDist,
                anchorLatitude = anchorLat,
                anchorLongitude = anchorLng,
                coverageRadiusMetres = radius,
                updatedAtMs = updatedAt,
                createdAtMs = createdAt,
                gpsAccuracyAtCalibrationMetres = gpsAcc,
                signedLateralOffsetMetres = signedLateral,
                centerlineOffsetZone = resolvedZone,
                isEnabled = isEnabled,
                editHistory = historyList,
                calibrationCode = obj.optString("calibrationCode", ""),
                projectId = obj.optString("projectId", ""),
                highwayId = obj.optString("highwayId", ""),
                laneOrDirection = obj.optString("laneOrDirection", ""),
                coverageBeforeMetres = coverageBefore,
                coverageAfterMetres = coverageAfter,
                startChainageMetres = startCh,
                endChainageMetres = endCh,
                verificationStatus = resolvedVerification,
                isManuallyAdjusted = isManuallyAdjusted,
                manuallyAdjustedFields = adjustedFields,
                metadataVersion = obj.optInt("metadataVersion", CURRENT_METADATA_VERSION),
                crs = obj.optString("crs", DEFAULT_CRS).ifBlank { DEFAULT_CRS },
                units = obj.optString("units", DEFAULT_UNITS).ifBlank { DEFAULT_UNITS },
                appendedToKmlKmz = obj.optBoolean("appendedToKmlKmz", false),
                sourceOrigin = resolvedOrigin,
                originalKmzMillimetres = origMillimetres,
                manualReferenceMillimetres = manualRefMillimetres,
                isFromProjectConsolidation = obj.optBoolean("isFromProjectConsolidation", false)
            )
        }
    }
}

data class KmzCalibrationApplicationResult(
    val status: KmzCalibrationCoverageStatus,
    val outputChainage: Chainage,
    val rawKmzChainage: Chainage,
    val appliedOffsetMetres: Long,
    val distanceFromAnchorMetres: Double?,
    val calibration: KmzManualCalibration?,
    val statusMessage: String,
    val outputChainageMillimetres: Long = outputChainage.totalMillimetres,
    val rawKmzChainageMillimetres: Long = rawKmzChainage.totalMillimetres,
    val selectionMode: CalibrationSelectionMode = CalibrationSelectionMode.AUTOMATIC,
    val coverageProgressFraction: Float = 0.5f,
    val dynamicStatus: CalibrationDynamicStatus = when (status) {
        KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE -> CalibrationDynamicStatus.WITHIN_RANGE
        KmzCalibrationCoverageStatus.OUTSIDE_2KM_RANGE -> CalibrationDynamicStatus.OUTSIDE_VERIFIED_RANGE
        KmzCalibrationCoverageStatus.GPS_UNAVAILABLE -> CalibrationDynamicStatus.WAITING_FOR_GPS
        KmzCalibrationCoverageStatus.NOT_CALIBRATED,
        KmzCalibrationCoverageStatus.ALIGNMENT_MISMATCH -> CalibrationDynamicStatus.MATCHED
    },
    val remainingCoverageMetres: Double? = null,
    val nextAvailableCalibration: KmzManualCalibration? = null,
    val distanceToNextRangeMetres: Double? = null,
    val isShiftedToNextRange: Boolean = false,
    val isInterpolatedTransition: Boolean = false,
    val effectiveAnchorDistanceMetres: Double? = null,
    val appliedOffsetMillimetres: Long = appliedOffsetMetres * Chainage.MILLIMETRES_PER_METRE
) {
    val isCalibratedOutputActive: Boolean
        get() = status == KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE

    val outputChainageFormatted: String
        get() = Chainage.formatStandardFromMillimetres(outputChainageMillimetres)

    val rawKmzChainageFormatted: String
        get() = Chainage.formatStandardFromMillimetres(rawKmzChainageMillimetres)

    val outputChainageFormattedPrecise: String
        get() = Chainage.formatMillimetres(outputChainageMillimetres)

    val rawKmzChainageFormattedPrecise: String
        get() = Chainage.formatMillimetres(rawKmzChainageMillimetres)
}

/**
 * Decision state of the Smart Calibration Suggestion Engine.
 */
enum class KmzCalibrationSuggestionStatus(
    val badgeLabel: String,
    val isEligible: Boolean
) {
    ELIGIBLE_SUGGEST_CALIBRATION("Suggest calibration", true),
    WAIT_POOR_GPS_ACCURACY("Wait", false),
    RECHECK_EXCESSIVE_LATERAL_OFFSET("Recheck alignment", false),
    WAIT_STABILIZING_SAMPLES("Stabilizing GPS", false),
    CONFLICTING_REFERENCE_NEARBY("Reference active", false),
    OUT_OF_ALIGNMENT_RANGE("Outside range", false),
    ALIGNMENT_OR_GPS_UNAVAILABLE("Waiting for GPS", false)
}

/**
 * Result of evaluating whether to suggest manual reference chainage calibration at the current GPS position.
 *
 * Eligibility rules:
 * 1. GPS horizontal accuracy <= ±5.0 m
 * 2. GPS position matches the selected KMZ/KML alignment
 * 3. Absolute perpendicular centerline offset <= 20.0 m
 * 4. Multiple reliable GPS samples confirm a stable position
 * 5. Correct carriageway and alignment identified
 * 6. No conflicting reference exists nearby
 * 7. Proposed reference position is within the alignment's valid chainage range
 */
data class KmzCalibrationSuggestion(
    val status: KmzCalibrationSuggestionStatus,
    val originalKmzChainage: Chainage?,
    val gpsAccuracyMetres: Float,
    val parallelOffset: ParallelCenterlineOffset,
    val matchedAlignmentId: String,
    val matchedAlignmentName: String,
    val stableSampleCount: Int,
    val requiredStableSamples: Int,
    val telemetryLine: String,
    val guidanceMessage: String,
    val coverageRadiusMetres: Double = KmzManualCalibration.DEFAULT_COVERAGE_RADIUS_METRES
) {
    val isEligible: Boolean
        get() = status.isEligible && originalKmzChainage != null
}

/**
 * Scope for the 500 m Before/After Chainage Comparison table.
 */
enum class CalibrationComparisonScope(val label: String) {
    ACTIVE_RANGE("±2.5 KM"),
    CUSTOM_RANGE("Custom"),
    FULL_ALIGNMENT("Full Alignment")
}

/**
 * Single row in the 500 m Before/After Chainage Comparison list.
 * Strictly computed from actual alignment geometry and verified calibration data.
 */
data class ChainageComparisonRow(
    val originalKmzMetres: Long,
    val correctedMetres: Long,
    val offsetMetres: Long,
    val distanceAlongMetres: Double,
    val isVerifiedReference: Boolean = false,
    val isCurrentVehicleRow: Boolean = false,
    val isCalibrated: Boolean = false,
    val calibrationCode: String? = null,
    val originalKmzMillimetres: Long = originalKmzMetres * Chainage.MILLIMETRES_PER_METRE,
    val correctedMillimetres: Long = correctedMetres * Chainage.MILLIMETRES_PER_METRE,
    val offsetMillimetres: Long = offsetMetres * Chainage.MILLIMETRES_PER_METRE
) {
    val originalFormatted: String get() = Chainage.formatStandardFromMillimetres(originalKmzMillimetres)
    val correctedFormatted: String get() = Chainage.formatStandardFromMillimetres(correctedMillimetres)
    val formattedOffset: String
        get() = when {
            !isCalibrated && offsetMillimetres == 0L -> "0 m"
            else -> Chainage.formatOffsetMetresStandard(offsetMillimetres)
        }
}

/**
 * Visual progression state of a 1 KM stone or 500 m intermediate marker relative to live GPS.
 */
enum class AlignmentStoneState {
    PASSED,
    CURRENT,
    UPCOMING
}

/**
 * Geometric 1 KM stone or 500 m intermediate marker positioned strictly along the loaded KMZ/KML centreline.
 */
data class AlignmentStoneMarker(
    val chainageMetres: Long,
    val correctedChainageMetres: Long,
    val label: String,
    val distanceAlongMetres: Double,
    val point: GeoPoint,
    val isKmStone: Boolean,
    val state: AlignmentStoneState
)

/**
 * Supported output formats for cumulative calibrated route export.
 */
enum class CumulativeExportFormat(
    val extension: String,
    val mimeType: String,
    val displayLabel: String
) {
    KMZ("kmz", "application/vnd.google-earth.kmz", "KMZ"),
    KML("kml", "application/vnd.google-earth.kml+xml", "KML")
}

/**
 * Validated outcome of a cumulative KMZ/KML export operation.
 */
data class CumulativeExportResult(
    val success: Boolean,
    val format: CumulativeExportFormat,
    val displayLocation: String,
    val calibratedSectionCount: Int = 0,
    val calibratedStationCount: Int = 0,
    val uncalibratedStationCount: Int = 0,
    val message: String
)

/**
 * Live UI state for cumulative KMZ/KML export progress and feedback.
 */
data class CumulativeExportUiState(
    val isExporting: Boolean = false,
    val progress: Float = 0f,
    val activeFormat: CumulativeExportFormat? = null,
    val lastSavedLocation: String? = null,
    val lastSavedFormat: CumulativeExportFormat? = null,
    val lastMessage: String? = null,
    val isError: Boolean = false,
    val updatedAtMs: Long = 0L
)

