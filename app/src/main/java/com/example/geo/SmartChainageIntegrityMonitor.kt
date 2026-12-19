package com.example.geo

import com.example.location.LocationState
import com.example.location.LocationStatus
import com.example.model.Chainage
import com.example.model.ChainageIntegrityDiagnosticEvent
import com.example.model.ChainageIntegrityResult
import com.example.model.ChainageMatchResult
import com.example.model.ChainageProgressionTrend
import com.example.model.ChainageSource
import com.example.model.DirectionDetectionState
import com.example.model.GeoPoint
import com.example.model.GpsAccuracyLevel
import com.example.model.IntegrityEventCategory
import com.example.model.IntegrityStatus
import com.example.model.KmzManualCalibration
import com.example.model.ManualChainageCalibrationState
import com.example.model.MatchConfidence
import com.example.model.RouteData
import com.example.model.TravelChainageDirection
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToLong

/**
 * Lightweight, strictly READ-ONLY Smart Chainage Integrity Monitor.
 *
 * Observes existing GPS, KMZ/KML alignment matching, KMZ calibration, direction, and manual override
 * state to surface concise diagnostic status and bounded warning/critical history without EVER
 * mutating chainage calculations, GPS coordinates, calibration offsets, direction state, or settings.
 */
class SmartChainageIntegrityMonitor(
    private val duplicateWarningCooldownMs: Long = 10_000L,
    private val maxContinuousObservationGapMs: Long = 60_000L
) {
    data class EvaluationOutput(
        val result: ChainageIntegrityResult,
        val diagnosticEvent: ChainageIntegrityDiagnosticEvent? = null,
        val wasDuplicateUpdate: Boolean = false
    )

    private data class ValidObservation(
        val point: GeoPoint,
        val fixTimeMs: Long,
        val originalChainageMetres: Long?,
        val originalChainageMillimetres: Long?,
        val distanceAlongMetres: Double?,
        val accuracyMetres: Float,
        val routeId: String?,
        val alignmentId: String,
        val directionSign: Int
    )

    private data class UpdateFingerprint(
        val fixTimeMs: Long,
        val lat: Double?,
        val lng: Double?,
        val accuracy: Float,
        val status: LocationStatus,
        val originalMm: Long?,
        val displayedMm: Long?,
        val source: ChainageSource,
        val confidence: MatchConfidence,
        val isManualActive: Boolean,
        val activeCalibrationId: String?,
        val appliedOffsetMm: Long?,
        val routeId: String?,
        val alignmentId: String
    )

    private data class Finding(
        val severity: IntegrityStatus,
        val category: IntegrityEventCategory,
        val message: String,
        val calibrationId: String? = null,
        val selectedRange: String? = null
    )

    private var lastValidObservation: ValidObservation? = null
    private var lastFingerprint: UpdateFingerprint? = null
    private var lastResult: ChainageIntegrityResult? = null
    private var lastRouteId: String? = null
    private var lastAlignmentId: String = ""
    private var lastManualActive: Boolean = false
    private var lastDirectionSign: Int = 0
    private var consecutiveConfirmedDirectionFixes: Int = 0
    private var lastRecordedWarningSignature: String? = null
    private var lastRecordedWarningTimeMs: Long = 0L

    @Synchronized
    fun reset() {
        lastValidObservation = null
        lastFingerprint = null
        lastResult = null
        lastRouteId = null
        lastAlignmentId = ""
        lastManualActive = false
        lastDirectionSign = 0
        consecutiveConfirmedDirectionFixes = 0
        lastRecordedWarningSignature = null
        lastRecordedWarningTimeMs = 0L
    }

    /**
     * Evaluates integrity for the latest observed state without mutating any input.
     */
    @Synchronized
    fun evaluate(
        locationState: LocationState,
        matchResult: ChainageMatchResult,
        routeData: RouteData? = null,
        calibrations: List<KmzManualCalibration> = emptyList(),
        activeCalibration: KmzManualCalibration? = null,
        manualState: ManualChainageCalibrationState = ManualChainageCalibrationState(),
        preferredGpsAccuracyThresholdMetres: Float = DEFAULT_PREFERRED_GPS_ACCURACY_M,
        nowMs: Long = System.currentTimeMillis()
    ): EvaluationOutput {
        val isManualActive = manualState.isActive ||
            matchResult.isManual ||
            matchResult.source == ChainageSource.MANUAL

        val routeId = routeData?.id
        val alignmentId = matchResult.matchedAlignmentId.ifBlank {
            routeData?.selectedAlignmentId ?: routeData?.activeAlignment?.id.orEmpty()
        }

        // Route or alignment switch resets consecutive jump/direction baseline (not an error)
        if (routeId != lastRouteId || (alignmentId.isNotEmpty() && lastAlignmentId.isNotEmpty() && alignmentId != lastAlignmentId)) {
            lastValidObservation = null
            lastDirectionSign = 0
            consecutiveConfirmedDirectionFixes = 0
            lastRouteId = routeId
            lastAlignmentId = alignmentId
        } else {
            lastRouteId = routeId
            if (alignmentId.isNotEmpty()) lastAlignmentId = alignmentId
        }

        // Transitioning out of MANUAL mode resets automatic jump baseline cleanly so Reset never triggers a false jump
        if (lastManualActive && !isManualActive) {
            lastValidObservation = null
            lastDirectionSign = 0
            consecutiveConfirmedDirectionFixes = 0
        }
        lastManualActive = isManualActive

        val originalMm = resolveOriginalChainageMillimetres(matchResult, isManualActive)
        val originalMetres = originalMm?.let { Chainage.millimetresToRoundedMetres(it) }
            ?: matchResult.rawUncorrectedChainage?.metres
            ?: if (!isManualActive && matchResult.source != ChainageSource.CUSTOM_CORRECTION) {
                matchResult.chainage?.metres
            } else {
                null
            }

        val displayedMm = if (isManualActive) {
            manualState.effectiveAnchorMillimetres
                ?: manualState.effectiveCurrentMillimetres
                ?: matchResult.effectivePreciseMillimetres
        } else {
            matchResult.effectivePreciseMillimetres
        }
        val displayedMetres = displayedMm?.let { Chainage.millimetresToRoundedMetres(it) }
            ?: matchResult.chainage?.metres

        val resolvedCalibration = resolveRelevantCalibration(
            matchResult = matchResult,
            calibrations = calibrations,
            activeCalibration = activeCalibration
        )
        val calIdLabel = resolvedCalibration?.displayCode
            ?: matchResult.calibrationCode?.takeIf { it.isNotBlank() }
        val calRangeLabel = resolvedCalibration?.let {
            "${Chainage(it.normalizedStartChainageMetres).format()} – ${Chainage(it.normalizedEndChainageMetres).format()}"
        }

        val appliedOffsetMm = resolveAppliedCalibrationOffsetMillimetres(matchResult)

        // Ignore duplicate identical updates (no false jump / no duplicate history)
        val fingerprint = UpdateFingerprint(
            fixTimeMs = locationState.lastFixTime,
            lat = locationState.point?.latitude,
            lng = locationState.point?.longitude,
            accuracy = locationState.accuracy,
            status = locationState.status,
            originalMm = originalMm,
            displayedMm = displayedMm,
            source = matchResult.source,
            confidence = matchResult.confidence,
            isManualActive = isManualActive,
            activeCalibrationId = resolvedCalibration?.id ?: matchResult.calibrationCode,
            appliedOffsetMm = appliedOffsetMm,
            routeId = routeId,
            alignmentId = alignmentId
        )
        val previousResult = lastResult
        if (fingerprint == lastFingerprint && previousResult != null) {
            return EvaluationOutput(
                result = previousResult,
                diagnosticEvent = null,
                wasDuplicateUpdate = true
            )
        }
        lastFingerprint = fingerprint

        val directionLabel = resolveDirectionLabel(matchResult, manualState)
        val accuracyThreshold = preferredGpsAccuracyThresholdMetres.coerceIn(5f, 50f)
        val gpsAvailable = isGpsSignalAvailable(locationState, matchResult)
        val gpsAccuracy = if (gpsAvailable && locationState.accuracy.isFinite() && locationState.accuracy > 0f) {
            locationState.accuracy
        } else if (gpsAvailable && matchResult.gpsAccuracy.isFinite() && matchResult.gpsAccuracy > 0f) {
            matchResult.gpsAccuracy
        } else {
            null
        }
        val gpsAccuracyLevel = assessGpsAccuracy(
            gpsAvailable = gpsAvailable,
            accuracyMetres = gpsAccuracy,
            preferredThresholdMetres = accuracyThreshold
        )

        // 1. Calibration Range Integrity Check (highest priority — CRITICAL if non-zero offset applied outside range)
        val calibrationFinding = if (!isManualActive) {
            checkCalibrationRangeIntegrity(
                matchResult = matchResult,
                originalMm = originalMm,
                originalMetres = originalMetres,
                displayedMm = displayedMm,
                appliedOffsetMm = appliedOffsetMm,
                calibrations = calibrations,
                resolvedCalibration = resolvedCalibration
            )
        } else {
            null
        }

        // 2. Manual Chainage Override Protection (never flag automatic diff or GPS movement as manual error)
        if (isManualActive) {
            // Keep GPS jump baseline cleared during manual mode so returning to auto after Reset is clean
            lastValidObservation = null
            val manualResult = when {
                !gpsAvailable -> ChainageIntegrityResult(
                    status = IntegrityStatus.UNAVAILABLE,
                    issue = "Manual Chainage Active – GPS signal unavailable",
                    originalChainage = originalMetres,
                    displayedChainage = displayedMetres,
                    gpsAccuracy = null,
                    calibrationId = calIdLabel,
                    timestamp = nowMs,
                    category = IntegrityEventCategory.MANUAL_OVERRIDE,
                    gpsAccuracyLevel = GpsAccuracyLevel.UNAVAILABLE,
                    travelDirection = directionLabel,
                    selectedRange = calRangeLabel,
                    isManualModeActive = true
                )
                gpsAccuracyLevel == GpsAccuracyLevel.POOR || gpsAccuracyLevel == GpsAccuracyLevel.DEGRADED -> {
                    val accText = gpsAccuracy?.let { "±${it.roundToLong()} m" } ?: "poor"
                    val msg = if (gpsAccuracyLevel == GpsAccuracyLevel.POOR) {
                        "GPS accuracy poor – $accText (Manual Chainage Active)"
                    } else {
                        "GPS accuracy degraded – $accText (Manual Chainage Active)"
                    }
                    ChainageIntegrityResult(
                        status = IntegrityStatus.WARNING,
                        issue = msg,
                        originalChainage = originalMetres,
                        displayedChainage = displayedMetres,
                        gpsAccuracy = gpsAccuracy,
                        calibrationId = calIdLabel,
                        timestamp = nowMs,
                        category = IntegrityEventCategory.GPS_ACCURACY,
                        gpsAccuracyLevel = gpsAccuracyLevel,
                        travelDirection = directionLabel,
                        selectedRange = calRangeLabel,
                        isManualModeActive = true
                    )
                }
                else -> ChainageIntegrityResult(
                    status = IntegrityStatus.NORMAL,
                    issue = "Manual Chainage Active – Automatic updates ignored",
                    originalChainage = originalMetres,
                    displayedChainage = displayedMetres,
                    gpsAccuracy = gpsAccuracy,
                    calibrationId = calIdLabel,
                    timestamp = nowMs,
                    category = IntegrityEventCategory.MANUAL_OVERRIDE,
                    gpsAccuracyLevel = gpsAccuracyLevel,
                    travelDirection = directionLabel,
                    selectedRange = calRangeLabel,
                    isManualModeActive = true
                )
            }
            val event = buildDedupedEventIfMeaningful(manualResult, nowMs)
            lastResult = manualResult
            return EvaluationOutput(result = manualResult, diagnosticEvent = event)
        }

        // 3. Temporary GPS Signal Loss / Insufficient Data (NEVER CRITICAL, NEVER NORMAL)
        if (!gpsAvailable) {
            // Reset jump baseline on temporary signal loss so re-acquisition never creates a false jump alert
            lastValidObservation = null
            if (calibrationFinding != null) {
                val critResult = ChainageIntegrityResult(
                    status = calibrationFinding.severity,
                    issue = calibrationFinding.message,
                    originalChainage = originalMetres,
                    displayedChainage = displayedMetres,
                    gpsAccuracy = gpsAccuracy,
                    calibrationId = calibrationFinding.calibrationId ?: calIdLabel,
                    timestamp = nowMs,
                    category = calibrationFinding.category,
                    gpsAccuracyLevel = GpsAccuracyLevel.UNAVAILABLE,
                    travelDirection = directionLabel,
                    selectedRange = calibrationFinding.selectedRange ?: calRangeLabel,
                    isManualModeActive = false
                )
                val event = buildDedupedEventIfMeaningful(critResult, nowMs)
                lastResult = critResult
                return EvaluationOutput(result = critResult, diagnosticEvent = event)
            }

            val unavailableResult = ChainageIntegrityResult(
                status = IntegrityStatus.UNAVAILABLE,
                issue = "Chainage integrity unavailable – GPS signal insufficient",
                originalChainage = originalMetres,
                displayedChainage = displayedMetres,
                gpsAccuracy = null,
                calibrationId = calIdLabel,
                timestamp = nowMs,
                category = IntegrityEventCategory.INSUFFICIENT_DATA,
                gpsAccuracyLevel = GpsAccuracyLevel.UNAVAILABLE,
                travelDirection = directionLabel,
                selectedRange = calRangeLabel,
                isManualModeActive = false
            )
            lastResult = unavailableResult
            return EvaluationOutput(result = unavailableResult, diagnosticEvent = null)
        }

        val findings = mutableListOf<Finding>()
        if (calibrationFinding != null) {
            findings.add(calibrationFinding)
        }

        val currentPoint = locationState.point!!
        val currentFixTimeMs = locationState.lastFixTime.takeIf { it > 0L } ?: nowMs
        val effectiveAccuracy = gpsAccuracy ?: accuracyThreshold

        // 4. Alignment Match Check (GPS cannot be reliably matched to selected KMZ/KML alignment)
        if (routeData != null && matchResult.confidence == MatchConfidence.NO_MATCH) {
            findings.add(
                Finding(
                    severity = IntegrityStatus.WARNING,
                    category = IntegrityEventCategory.ALIGNMENT_MATCH,
                    message = "GPS position cannot be matched reliably to selected alignment"
                )
            )
        }

        // 5. GPS Accuracy Monitoring
        if (gpsAccuracyLevel == GpsAccuracyLevel.POOR) {
            findings.add(
                Finding(
                    severity = IntegrityStatus.WARNING,
                    category = IntegrityEventCategory.GPS_ACCURACY,
                    message = "GPS accuracy poor – ±${effectiveAccuracy.roundToLong()} m"
                )
            )
        } else if (gpsAccuracyLevel == GpsAccuracyLevel.DEGRADED) {
            findings.add(
                Finding(
                    severity = IntegrityStatus.WARNING,
                    category = IntegrityEventCategory.GPS_ACCURACY,
                    message = "GPS accuracy degraded – ±${effectiveAccuracy.roundToLong()} m"
                )
            )
        }

        // 6. Consecutive Observation Checks: Smart Jump Detection, GPS/Chainage Mismatch, Direction Validation
        val currentDirSign = resolveDirectionSign(matchResult)
        val prevObs = lastValidObservation
        val isTimeMonotonic = prevObs != null && currentFixTimeMs > prevObs.fixTimeMs
        val elapsedMs = if (prevObs != null && isTimeMonotonic) currentFixTimeMs - prevObs.fixTimeMs else 0L

        if (prevObs != null && isTimeMonotonic && elapsedMs <= maxContinuousObservationGapMs) {
            val dtSec = (elapsedMs / 1000.0).coerceAtLeast(0.25)
            val gpsMovedM = GeoUtils.distanceMetres(prevObs.point, currentPoint)

            // Use observed GPS speed when available with generous highway acceleration margin,
            // capped by existing ChainageProgressionTracker.MAX_PLAUSIBLE_SPEED_MPS (55 m/s ~ 198 km/h).
            val reportedSpeedMps = locationState.speed?.takeIf { it.isFinite() && it >= 0f }?.toDouble()
            val accuracyMarginM = max(prevObs.accuracyMetres, effectiveAccuracy).toDouble() * 2.0 + 35.0
            val kinematicEnvelopeM = if (reportedSpeedMps != null && reportedSpeedMps > 0.5) {
                val allowedSpeedMps = (reportedSpeedMps * 1.65 + 12.0).coerceAtMost(ChainageProgressionTracker.MAX_PLAUSIBLE_SPEED_MPS)
                max(60.0, dtSec * allowedSpeedMps + accuracyMarginM)
            } else {
                max(
                    ChainageMatcher.SUDDEN_JUMP_THRESHOLD_METRES,
                    dtSec * ChainageProgressionTracker.MAX_PLAUSIBLE_SPEED_MPS + accuracyMarginM
                )
            }
            val hardPhysicalMaxM = max(
                ChainageMatcher.SUDDEN_JUMP_THRESHOLD_METRES,
                dtSec * ChainageProgressionTracker.MAX_PLAUSIBLE_SPEED_MPS + accuracyMarginM + 80.0
            )

            // 6a. Sudden GPS Position Jump
            if (gpsMovedM > hardPhysicalMaxM) {
                findings.add(
                    Finding(
                        severity = IntegrityStatus.WARNING,
                        category = IntegrityEventCategory.GPS_CHAINAGE_MISMATCH,
                        message = "GPS position jump detected – ${formatMetresInt(gpsMovedM.roundToLong())} m"
                    )
                )
            }

            // 6b. Smart Chainage Jump Detection (strictly on consecutive valid original chainages)
            if (prevObs.originalChainageMetres != null && originalMetres != null &&
                matchResult.confidence != MatchConfidence.NO_MATCH
            ) {
                val signedChainageDeltaM = originalMetres - prevObs.originalChainageMetres
                val absChainageDeltaM = abs(signedChainageDeltaM).toDouble()

                // Compare against kinematic envelope + GPS displacement
                val maxConsistentChainageM = max(kinematicEnvelopeM, gpsMovedM * 1.5 + accuracyMarginM)
                val isChainageMovedWithoutGps =
                    absChainageDeltaM >= 45.0 &&
                        gpsMovedM < 8.0 &&
                        effectiveAccuracy <= accuracyThreshold &&
                        prevObs.accuracyMetres <= accuracyThreshold

                if (absChainageDeltaM > hardPhysicalMaxM * 1.5 ||
                    (absChainageDeltaM > maxConsistentChainageM && absChainageDeltaM >= 500.0)
                ) {
                    findings.add(
                        Finding(
                            severity = IntegrityStatus.CRITICAL,
                            category = IntegrityEventCategory.CHAINAGE_JUMP,
                            message = "Chainage jump detected – ${formatMetresInt(abs(signedChainageDeltaM))} m"
                        )
                    )
                } else if (absChainageDeltaM > maxConsistentChainageM) {
                    findings.add(
                        Finding(
                            severity = IntegrityStatus.WARNING,
                            category = IntegrityEventCategory.CHAINAGE_JUMP,
                            message = "Chainage jump detected – ${formatMetresInt(abs(signedChainageDeltaM))} m"
                        )
                    )
                } else if (isChainageMovedWithoutGps) {
                    findings.add(
                        Finding(
                            severity = IntegrityStatus.WARNING,
                            category = IntegrityEventCategory.GPS_CHAINAGE_MISMATCH,
                            message = "Chainage changed by ${formatMetresInt(abs(signedChainageDeltaM))} m without GPS movement"
                        )
                    )
                }

                // 6c. Forward / Reverse Direction Validation (never warns during legitimate U-turn / DIRECTION_CHANGING)
                val isLegitimateTransition =
                    matchResult.smartDirectionState?.detectionState == DirectionDetectionState.DIRECTION_CHANGING ||
                        matchResult.smartDirectionState?.detectionState == DirectionDetectionState.DIRECTION_UNCERTAIN

                val minDirectionCheckMoveM = max(20.0, effectiveAccuracy.toDouble() * 1.5)
                if (!isLegitimateTransition &&
                    gpsMovedM >= minDirectionCheckMoveM &&
                    absChainageDeltaM >= minDirectionCheckMoveM &&
                    effectiveAccuracy <= accuracyThreshold
                ) {
                    // Check whether declared/established travel direction conflicts with observed chainage delta
                    val expectedSign = when {
                        currentDirSign != 0 && prevObs.directionSign == currentDirSign -> currentDirSign
                        currentDirSign != 0 -> currentDirSign
                        prevObs.directionSign != 0 && consecutiveConfirmedDirectionFixes >= 2 -> prevObs.directionSign
                        else -> 0
                    }
                    val observedChainageSign = if (signedChainageDeltaM > 0L) 1 else -1

                    if (expectedSign == 1 && observedChainageSign == -1) {
                        findings.add(
                            Finding(
                                severity = IntegrityStatus.WARNING,
                                category = IntegrityEventCategory.DIRECTION_MISMATCH,
                                message = "Forward movement detected with unexpected reverse chainage change"
                            )
                        )
                    } else if (expectedSign == -1 && observedChainageSign == 1) {
                        findings.add(
                            Finding(
                                severity = IntegrityStatus.WARNING,
                                category = IntegrityEventCategory.DIRECTION_MISMATCH,
                                message = "Reverse movement detected with unexpected forward chainage change"
                            )
                        )
                    }
                }

                // 6d. Sudden direction flip without supporting GPS movement
                if (!isLegitimateTransition &&
                    prevObs.directionSign != 0 &&
                    currentDirSign != 0 &&
                    currentDirSign != prevObs.directionSign &&
                    gpsMovedM < 5.0 &&
                    effectiveAccuracy <= accuracyThreshold
                ) {
                    findings.add(
                        Finding(
                            severity = IntegrityStatus.WARNING,
                            category = IntegrityEventCategory.DIRECTION_MISMATCH,
                            message = "Sudden direction change detected without supporting GPS movement"
                        )
                    )
                }
            }
        }

        // Track confirmed travel direction continuity
        if (currentDirSign != 0) {
            if (currentDirSign == lastDirectionSign) {
                consecutiveConfirmedDirectionFixes++
            } else {
                lastDirectionSign = currentDirSign
                consecutiveConfirmedDirectionFixes = 1
            }
        }

        // Update observation baseline when we have a usable GPS fix (skip corrupt critical-jump outlier so next valid fix isn't poisoned)
        val hasCriticalJump = findings.any {
            it.severity == IntegrityStatus.CRITICAL && it.category == IntegrityEventCategory.CHAINAGE_JUMP
        }
        if (!hasCriticalJump && (prevObs == null || currentFixTimeMs > prevObs.fixTimeMs || elapsedMs > maxContinuousObservationGapMs)) {
            lastValidObservation = ValidObservation(
                point = currentPoint,
                fixTimeMs = currentFixTimeMs,
                originalChainageMetres = originalMetres,
                originalChainageMillimetres = originalMm,
                distanceAlongMetres = matchResult.distanceAlongAlignmentMetres.takeIf { matchResult.confidence != MatchConfidence.NO_MATCH },
                accuracyMetres = effectiveAccuracy,
                routeId = routeId,
                alignmentId = alignmentId,
                directionSign = if (currentDirSign != 0) currentDirSign else lastDirectionSign
            )
        }

        // If no alignment/chainage exists yet and no critical/warning findings, report UNAVAILABLE rather than false NORMAL
        if (findings.isEmpty() && originalMetres == null && displayedMetres == null) {
            val noChainageResult = ChainageIntegrityResult(
                status = IntegrityStatus.UNAVAILABLE,
                issue = "Chainage integrity unavailable – Alignment or chainage data unavailable",
                originalChainage = null,
                displayedChainage = null,
                gpsAccuracy = gpsAccuracy,
                calibrationId = calIdLabel,
                timestamp = nowMs,
                category = IntegrityEventCategory.INSUFFICIENT_DATA,
                gpsAccuracyLevel = gpsAccuracyLevel,
                travelDirection = directionLabel,
                selectedRange = calRangeLabel,
                isManualModeActive = false
            )
            lastResult = noChainageResult
            return EvaluationOutput(result = noChainageResult, diagnosticEvent = null)
        }

        // Pick highest-severity finding (CRITICAL > WARNING > NORMAL)
        val topFinding = findings
            .sortedByDescending { severityRank(it.severity) }
            .firstOrNull()

        val result = if (topFinding != null) {
            ChainageIntegrityResult(
                status = topFinding.severity,
                issue = topFinding.message,
                originalChainage = originalMetres,
                displayedChainage = displayedMetres,
                gpsAccuracy = gpsAccuracy,
                calibrationId = topFinding.calibrationId ?: calIdLabel,
                timestamp = nowMs,
                category = topFinding.category,
                gpsAccuracyLevel = gpsAccuracyLevel,
                travelDirection = directionLabel,
                selectedRange = topFinding.selectedRange ?: calRangeLabel,
                isManualModeActive = false
            )
        } else {
            ChainageIntegrityResult(
                status = IntegrityStatus.NORMAL,
                issue = null,
                originalChainage = originalMetres,
                displayedChainage = displayedMetres,
                gpsAccuracy = gpsAccuracy,
                calibrationId = calIdLabel,
                timestamp = nowMs,
                category = null,
                gpsAccuracyLevel = gpsAccuracyLevel,
                travelDirection = directionLabel,
                selectedRange = calRangeLabel,
                isManualModeActive = false
            )
        }

        val event = buildDedupedEventIfMeaningful(result, nowMs)
        lastResult = result
        return EvaluationOutput(result = result, diagnosticEvent = event)
    }

    /**
     * Checks whether any calibration correction is being applied outside its selected original chainage range
     * or producing a conflicting correction result. Strictly read-only.
     */
    private fun checkCalibrationRangeIntegrity(
        matchResult: ChainageMatchResult,
        originalMm: Long?,
        originalMetres: Long?,
        displayedMm: Long?,
        appliedOffsetMm: Long?,
        calibrations: List<KmzManualCalibration>,
        resolvedCalibration: KmzManualCalibration?
    ): Finding? {
        if (originalMm == null || originalMetres == null) return null

        val hasNonZeroAppliedOffset = appliedOffsetMm != null && appliedOffsetMm != 0L
        val isCalibratedSource = matchResult.source == ChainageSource.CUSTOM_CORRECTION
        val deltaDisplayedMinusOrigMm = if (displayedMm != null) displayedMm - originalMm else 0L
        val isCorrectionActuallyApplied =
            hasNonZeroAppliedOffset || (isCalibratedSource && abs(deltaDisplayedMinusOrigMm) >= 500L)

        if (!isCorrectionActuallyApplied) return null

        // Identify the specific calibration record responsible for this correction
        val targetCal = resolvedCalibration ?: calibrations.firstOrNull { cal ->
            cal.isEnabled && cal.isVerified && (
                (!matchResult.calibrationCode.isNullOrBlank() && cal.displayCode.equals(matchResult.calibrationCode, ignoreCase = true)) ||
                    (appliedOffsetMm != null && abs(cal.offsetMillimetres - appliedOffsetMm) <= 500L)
                )
        } ?: return null

        val calCode = targetCal.displayCode
        val rangeStr = "${Chainage(targetCal.normalizedStartChainageMetres).format()} – ${Chainage(targetCal.normalizedEndChainageMetres).format()}"

        // 1. Check strict original-chainage range eligibility (NEVER use corrected chainage!)
        val withinSelectedRange = targetCal.isWithinOriginalChainageRangeMillimetres(originalMm)
        if (!withinSelectedRange) {
            return Finding(
                severity = IntegrityStatus.CRITICAL,
                category = IntegrityEventCategory.CALIBRATION_RANGE_VIOLATION,
                message = "$calCode correction outside selected range – ${Chainage(originalMetres).format()}",
                calibrationId = calCode,
                selectedRange = rangeStr
            )
        }

        // 2. Check for conflicting correction results from the same single calibration record
        // (Skip if multiple enabled calibrations simultaneously cover this original chainage, where blending is valid)
        val coveringEnabledCount = calibrations.count { cal ->
            cal.isEnabled && cal.isVerified && cal.isWithinOriginalChainageRangeMillimetres(originalMm)
        }
        if (coveringEnabledCount <= 1 && displayedMm != null) {
            val expectedCalibratedMm = originalMm + targetCal.offsetMillimetres
            if (abs(displayedMm - expectedCalibratedMm) > 1_000L) {
                return Finding(
                    severity = IntegrityStatus.CRITICAL,
                    category = IntegrityEventCategory.CALIBRATION_RANGE_VIOLATION,
                    message = "$calCode conflicting correction at ${Chainage(originalMetres).format()}",
                    calibrationId = calCode,
                    selectedRange = rangeStr
                )
            }
        }

        return null
    }

    private fun buildDedupedEventIfMeaningful(
        result: ChainageIntegrityResult,
        nowMs: Long
    ): ChainageIntegrityDiagnosticEvent? {
        if (result.status != IntegrityStatus.WARNING && result.status != IntegrityStatus.CRITICAL) {
            return null
        }
        val explanation = result.issue?.takeIf { it.isNotBlank() } ?: return null
        val category = result.category ?: IntegrityEventCategory.INSUFFICIENT_DATA
        val signature = "${result.status.name}|${category.name}|${result.calibrationId.orEmpty()}|$explanation"

        val isCooldownActive = signature == lastRecordedWarningSignature &&
            (nowMs - lastRecordedWarningTimeMs) in 0L until duplicateWarningCooldownMs
        if (isCooldownActive) {
            return null
        }

        lastRecordedWarningSignature = signature
        lastRecordedWarningTimeMs = nowMs

        return ChainageIntegrityDiagnosticEvent(
            timestamp = nowMs,
            severity = result.status,
            category = category,
            originalChainageMetres = result.originalChainage,
            correctedChainageMetres = result.displayedChainage,
            gpsAccuracyMetres = result.gpsAccuracy,
            direction = result.travelDirection,
            calibrationId = result.calibrationId,
            selectedRange = result.selectedRange,
            explanation = explanation
        )
    }

    private fun isGpsSignalAvailable(
        locationState: LocationState,
        matchResult: ChainageMatchResult
    ): Boolean {
        if (locationState.point == null) return false
        if (matchResult.isGpsStaleOrUnavailable) return false
        return when (locationState.status) {
            LocationStatus.READY, LocationStatus.POOR_ACCURACY -> true
            LocationStatus.IDLE,
            LocationStatus.ACQUIRING,
            LocationStatus.STALE,
            LocationStatus.PERMISSION_DENIED,
            LocationStatus.DISABLED -> false
        }
    }

    private fun assessGpsAccuracy(
        gpsAvailable: Boolean,
        accuracyMetres: Float?,
        preferredThresholdMetres: Float
    ): GpsAccuracyLevel {
        if (!gpsAvailable || accuracyMetres == null || !accuracyMetres.isFinite() || accuracyMetres <= 0f) {
            return GpsAccuracyLevel.UNAVAILABLE
        }
        val degradedUpperBound = max(preferredThresholdMetres * 1.6f, ChainageProgressionTracker.MAX_ANCHOR_GPS_ACCURACY_M)
        val poorBound = max(degradedUpperBound, ChainageProgressionTracker.MAX_TRACKING_GPS_ACCURACY_M)
        return when {
            accuracyMetres <= preferredThresholdMetres -> GpsAccuracyLevel.GOOD
            accuracyMetres <= poorBound -> GpsAccuracyLevel.DEGRADED
            else -> GpsAccuracyLevel.POOR
        }
    }

    private fun resolveOriginalChainageMillimetres(
        matchResult: ChainageMatchResult,
        isManualActive: Boolean
    ): Long? {
        matchResult.effectiveRawPreciseMillimetres?.let { return it }
        if (!isManualActive && matchResult.source != ChainageSource.CUSTOM_CORRECTION) {
            return matchResult.effectivePreciseMillimetres
        }
        return null
    }

    private fun resolveAppliedCalibrationOffsetMillimetres(matchResult: ChainageMatchResult): Long? {
        matchResult.calibrationOffsetMillimetres?.let { return it }
        if (matchResult.source == ChainageSource.CUSTOM_CORRECTION) {
            matchResult.manualCalibrationOffsetMetres?.let { return it * Chainage.MILLIMETRES_PER_METRE }
        }
        return null
    }

    private fun resolveRelevantCalibration(
        matchResult: ChainageMatchResult,
        calibrations: List<KmzManualCalibration>,
        activeCalibration: KmzManualCalibration?
    ): KmzManualCalibration? {
        val code = matchResult.calibrationCode?.takeIf { it.isNotBlank() }
        if (code != null) {
            calibrations.firstOrNull { it.displayCode.equals(code, ignoreCase = true) }?.let { return it }
            if (activeCalibration?.displayCode.equals(code, ignoreCase = true)) return activeCalibration
        }
        if (activeCalibration != null) return activeCalibration
        return calibrations.firstOrNull { it.isEnabled && it.isVerified }
    }

    private fun resolveDirectionLabel(
        matchResult: ChainageMatchResult,
        manualState: ManualChainageCalibrationState
    ): String {
        val manualDir = manualState.travelDirection
        if (manualState.isActive && manualDir != TravelChainageDirection.UNKNOWN) {
            return manualDir.label
        }
        if (matchResult.travelDirection != TravelChainageDirection.UNKNOWN) {
            return matchResult.travelDirection.label
        }
        return when (matchResult.smartDirectionState?.chainageTrend) {
            ChainageProgressionTrend.INCREASING -> TravelChainageDirection.FORWARD.label
            ChainageProgressionTrend.DECREASING -> TravelChainageDirection.REVERSE.label
            ChainageProgressionTrend.STATIONARY -> TravelChainageDirection.STATIONARY.label
            else -> {
                val side = matchResult.detectedSide.takeIf { !it.equals("Unknown", ignoreCase = true) && it.isNotBlank() }
                side ?: TravelChainageDirection.UNKNOWN.label
            }
        }
    }

    private fun resolveDirectionSign(matchResult: ChainageMatchResult): Int {
        if (matchResult.travelDirection.sign != 0) {
            return matchResult.travelDirection.sign
        }
        return when (matchResult.smartDirectionState?.chainageTrend) {
            ChainageProgressionTrend.INCREASING -> 1
            ChainageProgressionTrend.DECREASING -> -1
            else -> 0
        }
    }

    private fun severityRank(status: IntegrityStatus): Int = when (status) {
        IntegrityStatus.CRITICAL -> 3
        IntegrityStatus.WARNING -> 2
        IntegrityStatus.UNAVAILABLE -> 1
        IntegrityStatus.NORMAL -> 0
    }

    private fun formatMetresInt(metres: Long): String =
        NumberFormat.getIntegerInstance(Locale.US).format(metres)

    companion object {
        const val DEFAULT_PREFERRED_GPS_ACCURACY_M = 15.0f
    }
}
