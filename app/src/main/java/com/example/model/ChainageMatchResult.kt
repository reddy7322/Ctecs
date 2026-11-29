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
    val calibrationConflictIds: List<String> = emptyList()
) {
    val displayChainage: String
        get() = customChainageText?.takeIf { it.isNotBlank() }
            ?: chainage?.format()
            ?: if (isManual) "Manual" else "---"

    val displayKmChainage: String
        get() = customChainageText?.takeIf { it.isNotBlank() }?.let {
            if (it.startsWith("KM", ignoreCase = true)) it else "KM $it"
        } ?: if (chainage != null) "KM ${chainage.format()}" else if (isManual) "Manual" else "---"

    val formattedLateralOffsetBadge: String
        get() = parallelCenterlineOffset?.formattedBadge
            ?: if (confidence == MatchConfidence.NO_MATCH) {
                "OUTSIDE"
            } else {
                ParallelCenterlineOffset.formatLateralOffsetBadge(centerlineOffsetZone, offsetMetres)
            }

    companion object {
        fun noRoute(accuracy: Float = 0f) = ChainageMatchResult(
            confidence = MatchConfidence.NO_MATCH,
            gpsAccuracy = accuracy,
            statusMessage = "No route loaded",
            detectedSide = "Unknown",
            source = ChainageSource.GPS
        )

        fun manual(
            chainage: Chainage?,
            point: GeoPoint? = null,
            side: String = "Unknown",
            customText: String? = null
        ) = ChainageMatchResult(
            chainage = chainage,
            projectedPoint = point,
            confidence = MatchConfidence.HIGH,
            isManual = true,
            statusMessage = "Manual Chainage",
            detectedSide = side,
            source = ChainageSource.MANUAL,
            customChainageText = customText ?: chainage?.format()
        )
    }
}

/**
 * Synchronized Home Page Chainage Card display pair.
 * Derived from the single validated integer-millimetre chainage value so main chainage
 * and the tiny bottom-right millimetre readout are always mathematically aligned.
 *
 * Exclusively used on the Home Page Chainage Card — never in Camera, overlays, Gallery,
 * Routes, Survey, or other modules.
 */
data class HomeChainageDisplayParts(
    val mainChainage: String,
    val millimetreText: String,
    val hasNumericMillimetres: Boolean
)

/**
 * Computes synchronized main chainage + fractional millimetre text for the Home Page
 * Chainage Card from the central validated [ChainageMatchResult].
 *
 * Examples:
 * - 168100.456 m (168_100_456 mm) -> main "168+100", mm "456 mm"
 * - 168100.789 m (168_100_789 mm) -> main "168+100", mm "789 mm" (no rounding mismatch)
 * - 168100.000 m (whole metre)    -> main "168+100", mm "000 mm"
 * - 0.000 m                       -> main "0+000",   mm "000 mm"
 * - Unavailable / NO KMZ / no fix -> main "NO KMZ" or "--+---", mm "--- mm"
 */
fun resolveHomeChainageDisplayParts(
    matchResult: ChainageMatchResult,
    hasActiveRoute: Boolean,
    hasLocationFix: Boolean
): HomeChainageDisplayParts {
    fun formatFromPreciseMm(preciseMm: Long): HomeChainageDisplayParts {
        val wholeMetres = preciseMm / 1000L
        val fractionalMm = kotlin.math.abs(preciseMm % 1000L)
        return HomeChainageDisplayParts(
            mainChainage = Chainage(wholeMetres).format(),
            millimetreText = String.format(java.util.Locale.US, "%03d mm", fractionalMm),
            hasNumericMillimetres = true
        )
    }

    if (matchResult.source == ChainageSource.MANUAL || matchResult.isManual) {
        val hasCustomNonNumeric = !matchResult.customChainageText.isNullOrBlank() &&
            matchResult.chainage == null &&
            Chainage.parse(matchResult.customChainageText) == null
        if (hasCustomNonNumeric) {
            return HomeChainageDisplayParts(
                mainChainage = matchResult.displayChainage,
                millimetreText = "--- mm",
                hasNumericMillimetres = false
            )
        }
        val preciseMm = matchResult.preciseChainageMillimetres
            ?: matchResult.chainage?.totalMillimetres
            ?: matchResult.customChainageText?.let { Chainage.parse(it)?.totalMillimetres }
        return if (preciseMm != null) {
            formatFromPreciseMm(preciseMm)
        } else {
            HomeChainageDisplayParts(
                mainChainage = matchResult.displayChainage,
                millimetreText = "--- mm",
                hasNumericMillimetres = false
            )
        }
    }

    if (!hasActiveRoute) {
        return HomeChainageDisplayParts(
            mainChainage = "NO KMZ",
            millimetreText = "--- mm",
            hasNumericMillimetres = false
        )
    }

    val preciseMm = matchResult.preciseChainageMillimetres ?: matchResult.chainage?.totalMillimetres
    if (matchResult.chainage != null && preciseMm != null) {
        return formatFromPreciseMm(preciseMm)
    }

    return HomeChainageDisplayParts(
        mainChainage = if (!hasLocationFix) "--+---" else "--+---",
        millimetreText = "--- mm",
        hasNumericMillimetres = false
    )
}

