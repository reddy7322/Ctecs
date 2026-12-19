package com.example.model

enum class MatchConfidence {
    HIGH,     // Perpendicular offset <= 15m and GPS accuracy <= 10m
    MEDIUM,   // Offset 15m..35m or moderate GPS accuracy
    LOW,      // Offset > 35m, poor GPS fix, or sudden jump
    NO_MATCH  // No route loaded or GPS too far (> 100m)
}

/**
 * Result of matching a live GPS coordinate against the active route alignment.
 */
data class ChainageMatchResult(
    val chainage: Chainage? = null,
    val projectedPoint: GeoPoint? = null,
    val offsetMetres: Double = 0.0,
    val gpsAccuracy: Float = 0.0f,
    val confidence: MatchConfidence = MatchConfidence.NO_MATCH,
    val statusMessage: String = "No route loaded",
    val isManual: Boolean = false,
    val matchedAlignmentId: String = "",
    val matchedAlignmentName: String = "",
    val detectedSide: String = "Unknown", // "LHS", "RHS", "BHS", or "Unknown"
    val timestamp: Long = System.currentTimeMillis(),
    val source: ChainageSource = ChainageSource.GPS,
    val rawUncorrectedChainage: Chainage? = null,
    val correctionPointInfo: String? = null,

    // Precision KMZ Alignment Matching additions
    val matchedSegmentIndex: Int = -1,
    val matchedSegmentLengthM: Double = 0.0,
    val segmentProjectionT: Double = 0.0,
    val alignmentDirection: String = "INCREASING",
    val isUncertain: Boolean = false,
    val lastReliableChainage: Chainage? = null,
    val distanceAlongAlignmentMetres: Double = 0.0,
    val nearestReferenceMarkerLabel: String? = null,
    val bracketingMarkersInfo: String? = null,
    val sourceKmzReferenceStatus: String = "Valid",
    val customChainageText: String? = null,
    val smartDirectionState: SmartDirectionState? = null,
    val manualChainageMode: ManualChainageMode? = null,
    val travelDirection: TravelChainageDirection = TravelChainageDirection.UNKNOWN,
    val manualCalibrationAnchorMetres: Long? = null,
    val manualCalibrationOffsetMetres: Long? = null,
    val isManualCalibrationPendingGps: Boolean = false,
    val calibrationValidationStatus: String? = null,
    val calibrationValidationReason: String? = null,
    val calibrationAttemptedOffsetMetres: Long? = null,
    val distanceFromCalibrationAnchorMetres: Double? = null,
    val signedLateralOffsetMetres: Double = 0.0,
    val centerlineOffsetZone: CenterlineOffsetZone = CenterlineOffsetZone.OUTSIDE,
    val localTangentBearingDegrees: Double = 0.0,
    val parallelCenterlineOffset: ParallelCenterlineOffset? = null,
    val preciseChainageMillimetres: Long? = chainage?.totalMillimetres,
    val rawPreciseChainageMillimetres: Long? = rawUncorrectedChainage?.totalMillimetres,
    val calibrationReferenceMillimetres: Long? = null,
    val calibrationOffsetMillimetres: Long? = null,
    val calibrationCode: String? = null,
    val isGpsStaleOrUnavailable: Boolean = false,
    val gpsAvailabilityStatus: String = "READY",
    val gpsLastFixAgeMs: Long? = null
) {
    val effectivePreciseMillimetres: Long?
        get() {
            val chMm = chainage?.totalMillimetres
            val pMm = preciseChainageMillimetres
            return when {
                pMm != null && chMm != null && kotlin.math.abs(pMm - chMm) > Chainage.MILLIMETRES_PER_METRE -> chMm
                pMm != null -> pMm
                else -> chMm
            }
        }

    val effectiveRawPreciseMillimetres: Long?
        get() {
            val rawMm = rawUncorrectedChainage?.totalMillimetres
            val pRawMm = rawPreciseChainageMillimetres
            return when {
                pRawMm != null && rawMm != null && kotlin.math.abs(pRawMm - rawMm) > Chainage.MILLIMETRES_PER_METRE -> rawMm
                pRawMm != null -> pRawMm
                else -> rawMm
            }
        }

    val displayRawChainage: String?
        get() = effectiveRawPreciseMillimetres?.let { Chainage.formatStandardFromMillimetres(it) }

    val displayChainage: String
        get() = customChainageText?.takeIf { it.isNotBlank() }?.let { Chainage.sanitizeDisplayChainageText(it) }
            ?: effectivePreciseMillimetres?.let { Chainage.formatStandardFromMillimetres(it) }
            ?: if (isManual) "Manual" else "---"

    val displayKmChainage: String
        get() = customChainageText?.takeIf { it.isNotBlank() }?.let { raw ->
            val clean = Chainage.sanitizeDisplayChainageText(raw)
            if (clean.startsWith("KM", ignoreCase = true)) clean else "KM $clean"
        } ?: effectivePreciseMillimetres?.let { "KM ${Chainage.formatStandardFromMillimetres(it)}" }
            ?: if (isManual) "Manual" else "---"

    val formattedLateralOffsetBadge: String
        get() = parallelCenterlineOffset?.formattedBadge
            ?: if (confidence == MatchConfidence.NO_MATCH) {
                "OUTSIDE"
            } else {
                ParallelCenterlineOffset.formatLateralOffsetBadge(centerlineOffsetZone, offsetMetres)
            }

    companion object {
        fun noRoute(
            accuracy: Float = 0f,
            gpsAvailabilityStatus: String = "READY",
            isGpsStaleOrUnavailable: Boolean = false
        ) = ChainageMatchResult(
            confidence = MatchConfidence.NO_MATCH,
            gpsAccuracy = accuracy,
            statusMessage = "No route loaded",
            detectedSide = "Unknown",
            source = ChainageSource.GPS,
            isGpsStaleOrUnavailable = isGpsStaleOrUnavailable,
            gpsAvailabilityStatus = gpsAvailabilityStatus
        )

        fun manual(
            chainage: Chainage?,
            point: GeoPoint? = null,
            side: String = "Unknown",
            customText: String? = null,
            preciseMillimetres: Long? = chainage?.totalMillimetres
        ) = ChainageMatchResult(
            chainage = chainage,
            projectedPoint = point,
            confidence = MatchConfidence.HIGH,
            isManual = true,
            statusMessage = "Manual Chainage",
            detectedSide = side,
            source = ChainageSource.MANUAL,
            customChainageText = customText?.let { Chainage.sanitizeDisplayChainageText(it) }
                ?: preciseMillimetres?.let { Chainage.formatStandardFromMillimetres(it) },
            preciseChainageMillimetres = preciseMillimetres
        )
    }
}
