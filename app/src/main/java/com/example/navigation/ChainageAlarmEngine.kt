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
    val timestampMs: Long = System.currentTimeMillis(),
    val milestoneChainageMetres: Long = alarm.targetChainageMetres,
    val nextMilestoneMetres: Long? = null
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
    val statusDetail: String = phase.label,
    val nextMilestoneMetres: Long? = null,
    val lastAlertedMilestoneMetres: Long? = null
)

/**
 * Pure, thread-safe distance-based chainage alarm evaluation engine.
 *
 * Alert intervals are strictly measured by actual road chainage progression in metres
 * from the active KML/KMZ alignment engine (never elapsed time or straight-line GPS distance).
 *
 * Milestones are anchored to the target chainage:
 * - Approaching from lower chainage: target - k * interval (e.g. 165+900, 166+400, ..., 167+900, 168+400).
 * - Approaching from higher chainage: target + k * interval (e.g. 170+900, 170+400, ..., 168+900, 168+400).
 */
class ChainageAlarmEngine {

    private data class AlarmRuntimeTracker(
        var lastValidChainageMetres: Long? = null,
        var lastAlertedMilestoneMetres: Long? = null,
        var nextMilestoneMetres: Long? = null,
        var targetReached: Boolean = false,
        var lastAppliedIntervalMetres: Int = ChainageAlarmSettings.DEFAULT_ALERT_INTERVAL_METRES,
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
        val intervalMetres = settings.effectiveAlertIntervalMetres.toLong()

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

            val activeIds = settings.alarms.mapTo(HashSet()) { it.id }
            runtimeStates.keys.retainAll(activeIds)

            val resolvedSide = resolveEffectiveSide(matchResult, projectRoadSide, smartDirectionState)
            val resolvedDirection = resolveTravelDirection(smartDirectionState)
            val currentFormatted = Chainage(currentMetres).format()

            val triggers = mutableListOf<ChainageAlarmTriggerEvent>()
            for (alarm in settings.alarms) {
                if (!alarm.isEligibleForMonitoring()) {
                    runtimeStates.remove(alarm.id)
                    continue
                }
                if (alarm.isSnoozed(nowMs)) {
                    continue
                }
                if (alarm.targetReached || alarm.lifecycleState == ChainageAlarmLifecycleState.TRIGGERED) {
                    continue
                }

                val tracker = runtimeStates.getOrPut(alarm.id) {
                    AlarmRuntimeTracker(
                        lastValidChainageMetres = alarm.lastValidChainageMetres,
                        lastAlertedMilestoneMetres = alarm.lastAlertedMilestoneMetres,
                        nextMilestoneMetres = alarm.nextMilestoneMetres,
                        targetReached = alarm.targetReached,
                        lastAppliedIntervalMetres = settings.effectiveAlertIntervalMetres
                    )
                }

                // Hydrate from persisted state if process restarted and memory tracker was empty
                if (tracker.lastAlertedMilestoneMetres == null && alarm.lastAlertedMilestoneMetres != null) {
                    tracker.lastAlertedMilestoneMetres = alarm.lastAlertedMilestoneMetres
                }
                if (tracker.nextMilestoneMetres == null && alarm.nextMilestoneMetres != null) {
                    tracker.nextMilestoneMetres = alarm.nextMilestoneMetres
                }
                if (tracker.lastValidChainageMetres == null && alarm.lastValidChainageMetres != null) {
                    tracker.lastValidChainageMetres = alarm.lastValidChainageMetres
                }

                if (alarm.lifecycleState == ChainageAlarmLifecycleState.SNOOZED &&
                    alarm.snoozedUntilMs > 0L &&
                    nowMs >= alarm.snoozedUntilMs &&
                    tracker.lastClearedSnoozeExpiryMs != alarm.snoozedUntilMs
                ) {
                    tracker.lastAlertedMilestoneMetres = null
                    tracker.nextMilestoneMetres = null
                    tracker.targetReached = false
                    tracker.lastClearedSnoozeExpiryMs = alarm.snoozedUntilMs
                }

                if (tracker.targetReached) continue

                if (!matchesSideFilter(alarm.sideFilter, resolvedSide)) continue
                if (!matchesDirectionFilter(alarm.directionFilter, resolvedDirection)) continue

                val targetMetres = alarm.targetChainageMetres
                val absDist = abs(targetMetres - currentMetres)
                val previousValidMetres = tracker.lastValidChainageMetres

                // Detect global interval change dynamically without resetting alarm's alerted history
                val intervalChanged = tracker.lastAppliedIntervalMetres != settings.effectiveAlertIntervalMetres
                if (intervalChanged) {
                    tracker.lastAppliedIntervalMetres = settings.effectiveAlertIntervalMetres
                    tracker.nextMilestoneMetres = computeNextMilestoneStrictlyAhead(
                        currentMetres = currentMetres,
                        targetMetres = targetMetres,
                        intervalMetres = intervalMetres,
                        lastAlertedMilestoneMetres = tracker.lastAlertedMilestoneMetres
                    )
                }

                // Detect arrival first: within ARRIVAL_RADIUS_METRES OR crossed target on consecutive valid fixes
                val crossedTarget = previousValidMetres != null &&
                    ((previousValidMetres < targetMetres && currentMetres >= targetMetres) ||
                        (previousValidMetres > targetMetres && currentMetres <= targetMetres))
                val isArrival = absDist <= ARRIVAL_RADIUS_METRES || crossedTarget

                if (isArrival && tracker.lastAlertedMilestoneMetres != targetMetres) {
                    tracker.lastValidChainageMetres = currentMetres
                    tracker.lastAlertedMilestoneMetres = targetMetres
                    tracker.nextMilestoneMetres = null
                    tracker.targetReached = true
                    tracker.lastTriggerTimeMs = nowMs

                    triggers += ChainageAlarmTriggerEvent(
                        alarm = alarm,
                        stageMetres = 0,
                        isArrival = true,
                        remainingMetres = if (absDist <= ARRIVAL_RADIUS_METRES) absDist else 0L,
                        currentChainageMetres = currentMetres,
                        currentFormattedChainage = currentFormatted,
                        directionSide = resolvedSide ?: "Alignment",
                        travelDirectionLabel = resolvedDirection ?: "Tracking",
                        voiceAnnouncementText = formatVoiceAnnouncement(
                            targetFormatted = alarm.formattedTargetChainage,
                            stageMetres = 0,
                            remainingMetres = absDist,
                            isArrival = true,
                            currentFormatted = currentFormatted
                        ),
                        timestampMs = nowMs,
                        milestoneChainageMetres = targetMetres,
                        nextMilestoneMetres = null
                    )
                    continue
                }

                // Only trigger approaching milestones when moving toward target (or side/direction unknown)
                val approaching = isApproachingOrAtTarget(currentMetres, targetMetres, resolvedDirection)
                if (!approaching) {
                    tracker.lastValidChainageMetres = currentMetres
                    continue
                }

                val isApproachingFromLower = currentMetres < targetMetres

                // First time observing this alarm on a live route: initialize next upcoming milestone
                // WITHOUT back-firing historical milestones the vehicle already passed.
                if (tracker.nextMilestoneMetres == null) {
                    val exactOnMilestone = (absDist > ARRIVAL_RADIUS_METRES) && (absDist % intervalMetres == 0L)
                    if (exactOnMilestone && tracker.lastAlertedMilestoneMetres != currentMetres) {
                        val nextAfter = stepMilestoneTowardTarget(currentMetres, targetMetres, intervalMetres)
                        tracker.lastValidChainageMetres = currentMetres
                        tracker.lastAlertedMilestoneMetres = currentMetres
                        tracker.nextMilestoneMetres = nextAfter
                        tracker.lastTriggerTimeMs = nowMs
                        triggers += buildMilestoneEvent(
                            alarm = alarm,
                            milestoneMetres = currentMetres,
                            nextMilestoneMetres = nextAfter,
                            remainingMetres = absDist,
                            currentMetres = currentMetres,
                            currentFormatted = currentFormatted,
                            resolvedSide = resolvedSide,
                            resolvedDirection = resolvedDirection,
                            nowMs = nowMs
                        )
                    } else {
                        tracker.nextMilestoneMetres = computeNextMilestoneStrictlyAhead(
                            currentMetres = currentMetres,
                            targetMetres = targetMetres,
                            intervalMetres = intervalMetres,
                            lastAlertedMilestoneMetres = tracker.lastAlertedMilestoneMetres
                        )
                        tracker.lastValidChainageMetres = currentMetres
                    }
                    continue
                }

                // Verify the stored nextMilestone still lies on the same side of target as current position
                val pendingMilestone = tracker.nextMilestoneMetres!!
                val sameApproachSide = (isApproachingFromLower && pendingMilestone <= targetMetres) ||
                    (!isApproachingFromLower && pendingMilestone >= targetMetres)
                if (!sameApproachSide) {
                    tracker.nextMilestoneMetres = computeNextMilestoneStrictlyAhead(
                        currentMetres = currentMetres,
                        targetMetres = targetMetres,
                        intervalMetres = intervalMetres,
                        lastAlertedMilestoneMetres = tracker.lastAlertedMilestoneMetres
                    )
                    tracker.lastValidChainageMetres = currentMetres
                    continue
                }

                val reachedPending = if (isApproachingFromLower) {
                    currentMetres >= pendingMilestone
                } else {
                    currentMetres <= pendingMilestone
                }

                if (reachedPending) {
                    // If GPS skipped past multiple milestones (e.g. tunnel exit), announce ONLY the latest
                    // milestone reached — never burst/back-fire skipped historical milestones.
                    val reachedMilestone = latestReachedMilestone(
                        currentMetres = currentMetres,
                        targetMetres = targetMetres,
                        intervalMetres = intervalMetres
                    )
                    val remainingToTarget = abs(targetMetres - currentMetres)
                    val nextAfter = stepMilestoneTowardTarget(reachedMilestone, targetMetres, intervalMetres)

                    val prevAlertedMilestone = tracker.lastAlertedMilestoneMetres
                    tracker.lastValidChainageMetres = currentMetres
                    tracker.lastAlertedMilestoneMetres = reachedMilestone
                    tracker.nextMilestoneMetres = nextAfter
                    tracker.lastTriggerTimeMs = nowMs

                    if (reachedMilestone != prevAlertedMilestone &&
                        reachedMilestone != alarm.lastAlertedMilestoneMetres
                    ) {
                        triggers += buildMilestoneEvent(
                            alarm = alarm,
                            milestoneMetres = reachedMilestone,
                            nextMilestoneMetres = nextAfter,
                            remainingMetres = remainingToTarget,
                            currentMetres = currentMetres,
                            currentFormatted = currentFormatted,
                            resolvedSide = resolvedSide,
                            resolvedDirection = resolvedDirection,
                            nowMs = nowMs
                        )
                    }
                } else {
                    tracker.lastValidChainageMetres = currentMetres
                }
            }
            return triggers
        }
    }

    private fun buildMilestoneEvent(
        alarm: ChainageAlarmItem,
        milestoneMetres: Long,
        nextMilestoneMetres: Long?,
        remainingMetres: Long,
        currentMetres: Long,
        currentFormatted: String,
        resolvedSide: String?,
        resolvedDirection: String?,
        nowMs: Long
    ): ChainageAlarmTriggerEvent {
        val milestoneRemaining = abs(alarm.targetChainageMetres - milestoneMetres).toInt()
        val displayCurrent = Chainage(currentMetres).format()
        return ChainageAlarmTriggerEvent(
            alarm = alarm,
            stageMetres = milestoneRemaining,
            isArrival = false,
            remainingMetres = remainingMetres,
            currentChainageMetres = currentMetres,
            currentFormattedChainage = currentFormatted,
            directionSide = resolvedSide ?: "Alignment",
            travelDirectionLabel = resolvedDirection ?: "Tracking",
            voiceAnnouncementText = formatVoiceAnnouncement(
                targetFormatted = alarm.formattedTargetChainage,
                stageMetres = milestoneRemaining,
                remainingMetres = remainingMetres,
                isArrival = false,
                currentFormatted = displayCurrent
            ),
            timestampMs = nowMs,
            milestoneChainageMetres = milestoneMetres,
            nextMilestoneMetres = nextMilestoneMetres
        )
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
        val resolvedDir = reliableChainage?.let { resolveTravelDirection(smartDirectionState) }
        val intervalMetres = settings.effectiveAlertIntervalMetres.toLong()

        synchronized(lock) {
            for (alarm in settings.alarms) {
                val effectiveState = alarm.effectiveLifecycleState(nowMs)
                if (effectiveState == ChainageAlarmLifecycleState.DISMISSED) {
                    result[alarm.id] = ChainageAlarmLiveStatus(
                        alarmId = alarm.id,
                        phase = ChainageAlarmLivePhase.DISMISSED,
                        statusDetail = "Dismissed"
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
                if (effectiveState == ChainageAlarmLifecycleState.TRIGGERED || alarm.targetReached) {
                    val distM = reliableChainage?.let { abs(alarm.targetChainageMetres - it.metres) }
                    result[alarm.id] = ChainageAlarmLiveStatus(
                        alarmId = alarm.id,
                        phase = ChainageAlarmLivePhase.TRIGGERED,
                        distanceMetres = distM,
                        statusDetail = "Target reached"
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
                val nextMilestone = tracker?.nextMilestoneMetres
                    ?: alarm.nextMilestoneMetres
                    ?: computeNextMilestoneStrictlyAhead(
                        currentMetres = currentM,
                        targetMetres = alarm.targetChainageMetres,
                        intervalMetres = intervalMetres,
                        lastAlertedMilestoneMetres = tracker?.lastAlertedMilestoneMetres ?: alarm.lastAlertedMilestoneMetres
                    )

                val approaching = isApproachingOrAtTarget(currentM, alarm.targetChainageMetres, resolvedDir)
                val phase = when {
                    absDist <= ARRIVAL_RADIUS_METRES -> ChainageAlarmLivePhase.ARRIVED
                    !approaching -> ChainageAlarmLivePhase.PASSED
                    else -> ChainageAlarmLivePhase.APPROACHING
                }
                val detail = when (phase) {
                    ChainageAlarmLivePhase.ARRIVED -> "Target reached"
                    ChainageAlarmLivePhase.PASSED -> "Passed by ${formatDistanceShort(absDist)}"
                    else -> {
                        val nextPart = nextMilestone?.let { "Next ${Chainage(it).format()} · " }.orEmpty()
                        "${nextPart}${formatDistanceShort(absDist)} left"
                    }
                }
                result[alarm.id] = ChainageAlarmLiveStatus(
                    alarmId = alarm.id,
                    phase = phase,
                    distanceMetres = absDist,
                    nextPendingStageMetres = nextMilestone?.let { abs(alarm.targetChainageMetres - it).toInt() },
                    statusDetail = detail,
                    nextMilestoneMetres = nextMilestone,
                    lastAlertedMilestoneMetres = tracker?.lastAlertedMilestoneMetres ?: alarm.lastAlertedMilestoneMetres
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

    companion object {
        const val ARRIVAL_RADIUS_METRES = 35L
        private const val PASS_TOLERANCE_METRES = 20L
        private const val STALE_GPS_FIX_MS = 12_000L
        private const val MAX_PLAUSIBLE_JUMP_METRES = 700L

        /**
         * Returns the next upcoming road-chainage milestone strictly closer to [targetMetres]
         * than [currentMetres], anchored at target ± k * intervalMetres.
         * Never returns a historical milestone already passed.
         */
        fun computeNextMilestoneStrictlyAhead(
            currentMetres: Long,
            targetMetres: Long,
            intervalMetres: Long,
            lastAlertedMilestoneMetres: Long? = null
        ): Long? {
            val safeInterval = intervalMetres.coerceAtLeast(ChainageAlarmSettings.MIN_ALERT_INTERVAL_METRES.toLong())
            val dist = abs(targetMetres - currentMetres)
            if (dist <= ARRIVAL_RADIUS_METRES) return targetMetres
            val k = (dist - 1L) / safeInterval
            val candidate = if (currentMetres < targetMetres) {
                targetMetres - k * safeInterval
            } else {
                targetMetres + k * safeInterval
            }
            return if (candidate == lastAlertedMilestoneMetres) {
                stepMilestoneTowardTarget(candidate, targetMetres, safeInterval)
            } else {
                candidate
            }
        }

        /**
         * Returns the latest milestone reached/crossed at [currentMetres] anchored at target ± k * intervalMetres.
         */
        fun latestReachedMilestone(
            currentMetres: Long,
            targetMetres: Long,
            intervalMetres: Long
        ): Long {
            val safeInterval = intervalMetres.coerceAtLeast(ChainageAlarmSettings.MIN_ALERT_INTERVAL_METRES.toLong())
            val dist = abs(targetMetres - currentMetres)
            val k = (dist + safeInterval - 1L) / safeInterval
            return if (currentMetres < targetMetres) {
                (targetMetres - k * safeInterval).coerceAtMost(targetMetres)
            } else {
                (targetMetres + k * safeInterval).coerceAtLeast(targetMetres)
            }
        }

        /**
         * Steps one interval closer to [targetMetres] from [fromMilestoneMetres].
         */
        fun stepMilestoneTowardTarget(
            fromMilestoneMetres: Long,
            targetMetres: Long,
            intervalMetres: Long
        ): Long? {
            val safeInterval = intervalMetres.coerceAtLeast(ChainageAlarmSettings.MIN_ALERT_INTERVAL_METRES.toLong())
            if (fromMilestoneMetres == targetMetres) return null
            return if (fromMilestoneMetres < targetMetres) {
                (fromMilestoneMetres + safeInterval).coerceAtMost(targetMetres)
            } else {
                (fromMilestoneMetres - safeInterval).coerceAtLeast(targetMetres)
            }
        }

        fun formatVoiceAnnouncement(
            targetFormatted: String,
            stageMetres: Int,
            remainingMetres: Long = stageMetres.toLong(),
            isArrival: Boolean = stageMetres <= 0,
            currentFormatted: String? = null
        ): String {
            return if (isArrival) {
                if (!currentFormatted.isNullOrBlank()) {
                    "Target reached. Current chainage $currentFormatted, target $targetFormatted."
                } else {
                    "Target reached. Arriving at chainage $targetFormatted."
                }
            } else {
                val announcedMetres = if (remainingMetres > 0L) remainingMetres else stageMetres.toLong()
                val distPhrase = if (announcedMetres >= 1000L && announcedMetres % 1000L == 0L) {
                    "${announcedMetres / 1000L} kilometre" + if (announcedMetres >= 2000L) "s" else ""
                } else {
                    "$announcedMetres metres"
                }
                if (!currentFormatted.isNullOrBlank()) {
                    "Chainage $currentFormatted. $distPhrase remaining for target $targetFormatted."
                } else {
                    "$distPhrase remaining for chainage $targetFormatted."
                }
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
