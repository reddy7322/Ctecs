package com.example.navigation

import com.example.location.LocationState
import com.example.model.Chainage
import com.example.model.ChainageAlarmDirectionFilter
import com.example.model.ChainageAlarmItem
import com.example.model.ChainageAlarmLifecycleState
import com.example.model.ChainageAlarmSettings
import com.example.model.ChainageAlarmSideFilter
import com.example.model.ChainageMatchResult
import com.example.model.MatchConfidence
import com.example.model.RoadSide
import com.example.model.RouteData
import com.example.model.SmartDirectionState
import kotlin.math.abs

data class ChainageAlarmTriggerEvent(
    val alarm: ChainageAlarmItem,
    val stageMetres: Int,
    val isArrival: Boolean,
    val remainingMetres: Long,
    val currentChainageMetres: Long,
    val currentFormattedChainage: String,
    val directionSide: String,
    val travelDirectionLabel: String,
    val voiceAnnouncementText: String,
    val timestampMs: Long = System.currentTimeMillis()
)

enum class ChainageAlarmLivePhase(val label: String) {
    DISABLED("Paused"),
    DISMISSED("Dismissed"),
    COMPLETED("Completed"),
    SNOOZED("Snoozed"),
    TRIGGERED("Triggered"),
    GPS_WEAK("GPS Signal Weak"),
    NO_ROUTE("Waiting for Route"),
    SIDE_MISMATCH("Wrong Side"),
    DIRECTION_MISMATCH("Wrong Direction"),
    APPROACHING("Approaching"),
    ARRIVED("Target Reached"),
    PASSED("Passed")
}

data class ChainageAlarmLiveStatus(
    val alarmId: String,
    val phase: ChainageAlarmLivePhase,
    val distanceMetres: Long? = null,
    val nextPendingStageMetres: Int? = null,
    val statusDetail: String = phase.label
)

/**
 * Pure, thread-safe chainage alarm evaluation engine.
 * Reuses the active route, calibration, and smart direction telemetry without owning a GPS listener.
 */
class ChainageAlarmEngine {

    private data class AlarmRuntimeTracker(
        val triggeredStages: MutableSet<Int> = linkedSetOf(),
        var lastTriggerTimeMs: Long = 0L,
        var lastClearedSnoozeExpiryMs: Long = 0L
    )

    private val lock = Any()
    private val runtimeStates = mutableMapOf<String, AlarmRuntimeTracker>()
    private var lastSampleChainageMetres: Long? = null
    private var lastSampleTimeMs: Long = 0L

    fun reset() {
        synchronized(lock) {
            runtimeStates.clear()
            lastSampleChainageMetres = null
            lastSampleTimeMs = 0L
        }
    }

    fun resetAlarm(alarmId: String) {
        synchronized(lock) {
            runtimeStates.remove(alarmId)
        }
    }

    fun evaluate(
        locationState: LocationState?,
        matchResult: ChainageMatchResult,
        routeData: RouteData?,
        projectRoadSide: RoadSide,
        settings: ChainageAlarmSettings,
        smartDirectionState: SmartDirectionState? = matchResult.smartDirectionState,
        nowMs: Long = System.currentTimeMillis()
    ): List<ChainageAlarmTriggerEvent> {
        if (!settings.masterEnabled || settings.alarms.isEmpty()) return emptyList()
        if (routeData == null) return emptyList()

        val currentChainage = resolveReliableChainage(
            locationState = locationState,
            matchResult = matchResult,
            maxAccuracyMetres = settings.maxGpsAccuracyMetres,
            nowMs = nowMs
        ) ?: return emptyList()

        val currentMetres = currentChainage.metres
        synchronized(lock) {
            // Protect against sudden unrealistic GPS jumps (> 700 m inside < 2 s)
            val prevCh = lastSampleChainageMetres
            val prevTs = lastSampleTimeMs
            if (prevCh != null && prevTs > 0L && (nowMs - prevTs) in 1L..2_000L) {
                if (abs(currentMetres - prevCh) > MAX_PLAUSIBLE_JUMP_METRES) {
                    lastSampleChainageMetres = currentMetres
                    lastSampleTimeMs = nowMs
                    return emptyList()
                }
            }
            lastSampleChainageMetres = currentMetres
            lastSampleTimeMs = nowMs

            // Prune deleted alarms from memory map
            val activeIds = settings.alarms.mapTo(HashSet()) { it.id }
            runtimeStates.keys.retainAll(activeIds)

            val resolvedSide = resolveEffectiveSide(matchResult, projectRoadSide, smartDirectionState)
            val resolvedDirection = resolveTravelDirection(currentMetres, smartDirectionState)
            val currentFormatted = Chainage(currentMetres).format()

            val triggers = mutableListOf<ChainageAlarmTriggerEvent>()
            for (alarm in settings.alarms) {
                if (!alarm.isEligibleForMonitoring()) {
                    runtimeStates.remove(alarm.id)
                    continue
                }
                if (alarm.isSnoozed(nowMs)) {
                    // Never fire or loop while alarm is snoozed
                    continue
                }

                val tracker = runtimeStates.getOrPut(alarm.id) { AlarmRuntimeTracker() }
                val absDist = abs(alarm.targetChainageMetres - currentMetres)
                val stagesDesc = alarm.normalizedStagesDescending
                val maxStage = stagesDesc.firstOrNull() ?: 500

                // Snooze window just expired -> clear previous triggered stages once so alert can re-fire
                if (alarm.lifecycleState == ChainageAlarmLifecycleState.SNOOZED &&
                    alarm.snoozedUntilMs > 0L &&
                    nowMs >= alarm.snoozedUntilMs &&
                    tracker.lastClearedSnoozeExpiryMs != alarm.snoozedUntilMs
                ) {
                    tracker.triggeredStages.clear()
                    tracker.lastClearedSnoozeExpiryMs = alarm.snoozedUntilMs
                }

                // Prevent duplicate re-trigger after process restart for the exact same persisted stage
                val persistedStage = alarm.lastTriggeredStageMetres
                if (alarm.lifecycleState == ChainageAlarmLifecycleState.TRIGGERED &&
                    persistedStage != null &&
                    persistedStage !in tracker.triggeredStages
                ) {
                    stagesDesc.filter { it >= persistedStage }.forEach { tracker.triggeredStages.add(it) }
                }

                // Auto re-arm once vehicle moves cleanly away beyond maxStage + rearmDistanceMetres,
                // EXCEPT for DISMISSED/COMPLETED/DISABLED alarms (already skipped above) and TRIGGERED
                // alarms awaiting explicit user dismissal/snooze/reactivation.
                if (alarm.lifecycleState != ChainageAlarmLifecycleState.TRIGGERED &&
                    tracker.triggeredStages.isNotEmpty() &&
                    absDist >= (maxStage + alarm.rearmDistanceMetres).toLong()
                ) {
                    tracker.triggeredStages.clear()
                }

                if (!matchesSideFilter(alarm.sideFilter, resolvedSide)) continue
                if (!matchesDirectionFilter(alarm.directionFilter, resolvedDirection)) continue

                val isMovingTowardTarget = isApproachingOrAtTarget(
                    currentMetres = currentMetres,
                    targetMetres = alarm.targetChainageMetres,
                    direction = resolvedDirection
                )
                if (!isMovingTowardTarget) continue

                val matchedStage = selectStageToTrigger(
                    absDistanceMetres = absDist,
                    stagesDescending = stagesDesc,
                    alreadyTriggered = tracker.triggeredStages
                )
                if (matchedStage != null) {
                    // Mark this stage and any larger warning stage as consumed so skipped stages don't back-fire
                    stagesDesc.filter { it >= matchedStage }.forEach { tracker.triggeredStages.add(it) }
                    tracker.lastTriggerTimeMs = nowMs

                    val isArrival = matchedStage <= ARRIVAL_RADIUS_METRES && absDist <= ARRIVAL_RADIUS_METRES
                    val effectiveArrival = matchedStage == 0 || isArrival
                    triggers += ChainageAlarmTriggerEvent(
                        alarm = alarm,
                        stageMetres = matchedStage,
                        isArrival = effectiveArrival,
                        remainingMetres = absDist,
                        currentChainageMetres = currentMetres,
                        currentFormattedChainage = currentFormatted,
                        directionSide = resolvedSide ?: "Alignment",
                        travelDirectionLabel = resolvedDirection ?: "Tracking",
                        voiceAnnouncementText = formatVoiceAnnouncement(
                            targetFormatted = alarm.formattedTargetChainage,
                            stageMetres = matchedStage,
                            remainingMetres = absDist,
                            isArrival = effectiveArrival
                        ),
                        timestampMs = nowMs
                    )
                }
            }
            return triggers
        }
    }

    fun computeLiveStatusList(
        locationState: LocationState?,
        matchResult: ChainageMatchResult,
        routeData: RouteData?,
        projectRoadSide: RoadSide,
        settings: ChainageAlarmSettings,
        smartDirectionState: SmartDirectionState? = matchResult.smartDirectionState,
        nowMs: Long = System.currentTimeMillis()
    ): Map<String, ChainageAlarmLiveStatus> {
        val result = linkedMapOf<String, ChainageAlarmLiveStatus>()
        val reliableChainage = resolveReliableChainage(
            locationState = locationState,
            matchResult = matchResult,
            maxAccuracyMetres = settings.maxGpsAccuracyMetres,
            nowMs = nowMs
        )
        val resolvedSide = resolveEffectiveSide(matchResult, projectRoadSide, smartDirectionState)
        val resolvedDir = reliableChainage?.let { resolveTravelDirection(it.metres, smartDirectionState) }

        synchronized(lock) {
            for (alarm in settings.alarms) {
                val effectiveState = alarm.effectiveLifecycleState(nowMs)
                if (effectiveState == ChainageAlarmLifecycleState.DISMISSED) {
                    result[alarm.id] = ChainageAlarmLiveStatus(
                        alarmId = alarm.id,
                        phase = ChainageAlarmLivePhase.DISMISSED,
                        statusDetail = "Dismissed · Toggle on to re-arm"
                    )
                    continue
                }
                if (effectiveState == ChainageAlarmLifecycleState.COMPLETED) {
                    result[alarm.id] = ChainageAlarmLiveStatus(
                        alarmId = alarm.id,
                        phase = ChainageAlarmLivePhase.COMPLETED,
                        statusDetail = "Completed"
                    )
                    continue
                }
                if (!settings.masterEnabled || !alarm.enabled || effectiveState == ChainageAlarmLifecycleState.DISABLED) {
                    result[alarm.id] = ChainageAlarmLiveStatus(
                        alarmId = alarm.id,
                        phase = ChainageAlarmLivePhase.DISABLED,
                        statusDetail = "Paused"
                    )
                    continue
                }
                if (effectiveState == ChainageAlarmLifecycleState.SNOOZED) {
                    val remainingMs = (alarm.snoozedUntilMs - nowMs).coerceAtLeast(0L)
                    val remainingMin = ((remainingMs + 59_999L) / 60_000L).coerceAtLeast(1L)
                    val distM = reliableChainage?.let { abs(alarm.targetChainageMetres - it.metres) }
                    result[alarm.id] = ChainageAlarmLiveStatus(
                        alarmId = alarm.id,
                        phase = ChainageAlarmLivePhase.SNOOZED,
                        distanceMetres = distM,
                        statusDetail = "Snoozed · ${remainingMin}m left"
                    )
                    continue
                }
                if (effectiveState == ChainageAlarmLifecycleState.TRIGGERED) {
                    val distM = reliableChainage?.let { abs(alarm.targetChainageMetres - it.metres) }
                    val distPart = distM?.let { "${formatDistanceShort(it)} · " }.orEmpty()
                    result[alarm.id] = ChainageAlarmLiveStatus(
                        alarmId = alarm.id,
                        phase = ChainageAlarmLivePhase.TRIGGERED,
                        distanceMetres = distM,
                        statusDetail = "${distPart}Dismiss to deactivate"
                    )
                    continue
                }
                if (routeData == null) {
                    result[alarm.id] = ChainageAlarmLiveStatus(
                        alarmId = alarm.id,
                        phase = ChainageAlarmLivePhase.NO_ROUTE,
                        statusDetail = "Load KMZ/KML route"
                    )
                    continue
                }
                if (reliableChainage == null) {
                    result[alarm.id] = ChainageAlarmLiveStatus(
                        alarmId = alarm.id,
                        phase = ChainageAlarmLivePhase.GPS_WEAK,
                        statusDetail = "Waiting for valid GPS fix"
                    )
                    continue
                }

                val currentM = reliableChainage.metres
                val absDist = abs(alarm.targetChainageMetres - currentM)
                val tracker = runtimeStates[alarm.id]
                val nextStage = alarm.normalizedStagesDescending
                    .firstOrNull { stage -> tracker == null || stage !in tracker.triggeredStages }

                if (!matchesSideFilter(alarm.sideFilter, resolvedSide)) {
                    result[alarm.id] = ChainageAlarmLiveStatus(
                        alarmId = alarm.id,
                        phase = ChainageAlarmLivePhase.SIDE_MISMATCH,
                        distanceMetres = absDist,
                        nextPendingStageMetres = nextStage,
                        statusDetail = "${formatDistanceShort(absDist)} away · Side ${resolvedSide ?: "--"}"
                    )
                    continue
                }
                if (!matchesDirectionFilter(alarm.directionFilter, resolvedDir)) {
                    result[alarm.id] = ChainageAlarmLiveStatus(
                        alarmId = alarm.id,
                        phase = ChainageAlarmLivePhase.DIRECTION_MISMATCH,
                        distanceMetres = absDist,
                        nextPendingStageMetres = nextStage,
                        statusDetail = "${formatDistanceShort(absDist)} away · Dir ${resolvedDir ?: "--"}"
                    )
                    continue
                }

                val approaching = isApproachingOrAtTarget(currentM, alarm.targetChainageMetres, resolvedDir)
                val phase = when {
                    absDist <= ARRIVAL_RADIUS_METRES -> ChainageAlarmLivePhase.ARRIVED
                    !approaching -> ChainageAlarmLivePhase.PASSED
                    else -> ChainageAlarmLivePhase.APPROACHING
                }
                val detail = when (phase) {
                    ChainageAlarmLivePhase.ARRIVED -> "Target reached (${formatDistanceShort(absDist)})"
                    ChainageAlarmLivePhase.PASSED -> "Passed by ${formatDistanceShort(absDist)}"
                    else -> "${formatDistanceShort(absDist)} remaining"
                }
                result[alarm.id] = ChainageAlarmLiveStatus(
                    alarmId = alarm.id,
                    phase = phase,
                    distanceMetres = absDist,
                    nextPendingStageMetres = nextStage,
                    statusDetail = detail
                )
            }
        }
        return result
    }

    private fun resolveReliableChainage(
        locationState: LocationState?,
        matchResult: ChainageMatchResult,
        maxAccuracyMetres: Float,
        nowMs: Long
    ): Chainage? {
        if (locationState == null || locationState.point == null || !locationState.isUsable) return null
        if (locationState.accuracy > maxAccuracyMetres) return null
        if (locationState.lastFixTime > 0L && (nowMs - locationState.lastFixTime) > STALE_GPS_FIX_MS) return null
        if (matchResult.confidence == MatchConfidence.NO_MATCH || matchResult.isGpsStaleOrUnavailable) return null
        return matchResult.chainage
    }

    private fun resolveEffectiveSide(
        matchResult: ChainageMatchResult,
        projectRoadSide: RoadSide,
        smartDirectionState: SmartDirectionState?
    ): String? {
        smartDirectionState?.confirmedBinarySide?.let { return it }
        val matchSide = matchResult.detectedSide.trim().uppercase()
        if (matchSide == "LHS" || matchSide == "RHS") return matchSide
        return when (projectRoadSide) {
            RoadSide.LHS -> "LHS"
            RoadSide.RHS -> "RHS"
            else -> null
        }
    }

    private fun resolveTravelDirection(
        currentMetres: Long,
        smartDirectionState: SmartDirectionState?
    ): String? {
        smartDirectionState?.let { s ->
            when {
                s.confirmedBinarySide == "LHS" -> return "FWD"
                s.confirmedBinarySide == "RHS" -> return "REV"
                s.isIncreasingChainage == true -> return "FWD"
                s.isIncreasingChainage == false -> return "REV"
            }
        }
        return null
    }

    private fun matchesSideFilter(filter: ChainageAlarmSideFilter, resolvedSide: String?): Boolean {
        return when (filter) {
            ChainageAlarmSideFilter.ANY -> true
            ChainageAlarmSideFilter.LHS -> resolvedSide.isNullOrBlank() || resolvedSide.equals("LHS", ignoreCase = true)
            ChainageAlarmSideFilter.RHS -> resolvedSide.isNullOrBlank() || resolvedSide.equals("RHS", ignoreCase = true)
        }
    }

    private fun matchesDirectionFilter(
        filter: ChainageAlarmDirectionFilter,
        resolvedDirection: String?
    ): Boolean {
        return when (filter) {
            ChainageAlarmDirectionFilter.ANY -> true
            ChainageAlarmDirectionFilter.FWD -> resolvedDirection == null || resolvedDirection == "FWD"
            ChainageAlarmDirectionFilter.REV -> resolvedDirection == null || resolvedDirection == "REV"
        }
    }

    private fun isApproachingOrAtTarget(
        currentMetres: Long,
        targetMetres: Long,
        direction: String?
    ): Boolean {
        val signedDiff = targetMetres - currentMetres
        if (abs(signedDiff) <= ARRIVAL_RADIUS_METRES) return true
        return when (direction) {
            "FWD" -> signedDiff >= -PASS_TOLERANCE_METRES
            "REV" -> signedDiff <= PASS_TOLERANCE_METRES
            else -> true
        }
    }

    private fun selectStageToTrigger(
        absDistanceMetres: Long,
        stagesDescending: List<Int>,
        alreadyTriggered: Set<Int>
    ): Int? {
        val arrivalStage = stagesDescending.firstOrNull { it == 0 }
        if (arrivalStage != null && arrivalStage !in alreadyTriggered && absDistanceMetres <= ARRIVAL_RADIUS_METRES) {
            return arrivalStage
        }
        // Check smallest enclosing un-triggered distance stage so we announce the tightest matching threshold
        val candidateAdvance = stagesDescending
            .filter { it > 0 }
            .sorted()
            .firstOrNull { stage ->
                absDistanceMetres <= stage.toLong() && stage !in alreadyTriggered
            }
        return candidateAdvance
    }

    companion object {
        const val ARRIVAL_RADIUS_METRES = 35L
        private const val PASS_TOLERANCE_METRES = 20L
        private const val STALE_GPS_FIX_MS = 12_000L
        private const val MAX_PLAUSIBLE_JUMP_METRES = 700L

        fun formatVoiceAnnouncement(
            targetFormatted: String,
            stageMetres: Int,
            remainingMetres: Long = stageMetres.toLong(),
            isArrival: Boolean = stageMetres <= 0
        ): String {
            return if (isArrival) {
                "Arriving at chainage $targetFormatted"
            } else {
                val announcedMetres = if (stageMetres > 0) stageMetres else remainingMetres.toInt()
                "$announcedMetres metres remaining for chainage $targetFormatted"
            }
        }

        fun formatDistanceShort(metres: Long): String {
            return if (metres >= 1000L) {
                String.format(java.util.Locale.US, "%.2f km", metres / 1000.0)
            } else {
                "$metres m"
            }
        }
    }
}
