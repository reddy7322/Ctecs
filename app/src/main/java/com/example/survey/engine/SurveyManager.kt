package com.example.survey.engine

import android.content.Context
import com.example.geo.GeoUtils
import com.example.model.Chainage
import com.example.model.GeoPoint
import com.example.survey.data.SaveStatus
import com.example.survey.data.SurveyRepository
import com.example.survey.model.CheckpointPrompt
import com.example.survey.model.DynamicJointMetadata
import com.example.survey.model.DynamicJointStatus
import com.example.survey.model.JointConnectionMode
import com.example.survey.model.KmMarkerType
import com.example.survey.model.LockedSurveyProjectInfo
import com.example.survey.model.OffsetSide
import com.example.survey.model.RoadSide
import com.example.survey.model.SurveyDirection
import com.example.survey.model.SurveyLane
import com.example.survey.model.SurveyMarker
import com.example.survey.model.SurveyPoint
import com.example.survey.model.SurveySession
import com.example.survey.model.SurveySettings
import com.example.survey.model.SurveyStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs

data class RelocationState(
    val lastPoint: GeoPoint,
    val currentPoint: GeoPoint,
    val distanceM: Double,
    val bearingDeg: Double
)

data class DirectionReversalState(
    val distanceReversedM: Double,
    val newHeadingDeg: Float,
    val currentPoint: GeoPoint
)

class SurveyManager(
    private val context: Context,
    val repository: SurveyRepository,
    private val scope: CoroutineScope
) {
    val activeSession: StateFlow<SurveySession?> = repository.activeSession
    val saveStatus: StateFlow<SaveStatus> = repository.saveStatus

    val gpsQualityFilter = HighwayGpsQualityFilter()

    private val stateLock = Any()
    private val writeMutex = Mutex()
    private var trackedSessionId: String? = null
    private var trackedDistanceMetres: Double = 0.0
    private var lastAcceptedPoint: GeoPoint? = null
    private var lastAcceptedTimestampMs: Long = 0L

    private val _trackingTelemetry = MutableStateFlow(SurveyTrackingTelemetry())
    val trackingTelemetry: StateFlow<SurveyTrackingTelemetry> = _trackingTelemetry.asStateFlow()

    private val _relocationPrompt = MutableStateFlow<RelocationState?>(null)
    val relocationPrompt: StateFlow<RelocationState?> = _relocationPrompt.asStateFlow()

    private val _directionReversalPrompt = MutableStateFlow<DirectionReversalState?>(null)
    val directionReversalPrompt: StateFlow<DirectionReversalState?> = _directionReversalPrompt.asStateFlow()

    private val _checkpointPrompt = MutableStateFlow<CheckpointPrompt?>(null)
    val checkpointPrompt: StateFlow<CheckpointPrompt?> = _checkpointPrompt.asStateFlow()

    private val _endingChainageReachedPrompt = MutableStateFlow<Boolean>(false)
    val endingChainageReachedPrompt: StateFlow<Boolean> = _endingChainageReachedPrompt.asStateFlow()

    private val _livePreciseChainageMillimetres = MutableStateFlow<Long?>(null)
    val livePreciseChainageMillimetres: StateFlow<Long?> = _livePreciseChainageMillimetres.asStateFlow()

    // Strict Project Lock & Isolation state
    private val _lockedProjectInfo = MutableStateFlow<LockedSurveyProjectInfo?>(null)
    val lockedProjectInfo: StateFlow<LockedSurveyProjectInfo?> = _lockedProjectInfo.asStateFlow()

    private val _projectUnavailableError = MutableStateFlow<String?>(null)
    val projectUnavailableError: StateFlow<String?> = _projectUnavailableError.asStateFlow()

    // Smart Dynamic Survey Joint state (strictly same-project, max 200 m)
    private val _jointStatus = MutableStateFlow(DynamicJointStatus.IDLE)
    val jointStatus: StateFlow<DynamicJointStatus> = _jointStatus.asStateFlow()

    private val _jointStatusMessage = MutableStateFlow("")
    val jointStatusMessage: StateFlow<String> = _jointStatusMessage.asStateFlow()

    private val _activeJointMetadata = MutableStateFlow<DynamicJointMetadata?>(null)
    val activeJointMetadata: StateFlow<DynamicJointMetadata?> = _activeJointMetadata.asStateFlow()

    private val _mergedMasterCentreline = MutableStateFlow<List<GeoPoint>>(emptyList())
    val mergedMasterCentreline: StateFlow<List<GeoPoint>> = _mergedMasterCentreline.asStateFlow()

    private val _surveySettings = MutableStateFlow(SurveySettings())
    val surveySettings: StateFlow<SurveySettings> = _surveySettings.asStateFlow()

    // Cached same-project previous survey tracks for fast 200 m joint evaluation
    @Volatile
    private var cachedSameProjectTracks: List<ExistingSurveyTrack> = emptyList()
    @Volatile
    private var lastJointDetectionResult: DynamicJointDetectionResult? = null
    @Volatile
    private var jointAttemptedForSessionId: String? = null

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val activePoints: StateFlow<List<SurveyPoint>> = repository.activeSession.flatMapLatest { session ->
        if (session != null) repository.getPointsFlow(session.id) else flowOf(emptyList())
    }.stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val activeMarkers: StateFlow<List<SurveyMarker>> = repository.activeSession.flatMapLatest { session ->
        if (session != null) repository.getMarkersFlow(session.id) else flowOf(emptyList())
    }.stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    /**
     * Returns true whenever Survey Mode holds an active project lock.
     * Project switching (manual or GPS auto-switch) MUST be blocked while this is true.
     */
    fun isSurveyProjectLocked(): Boolean {
        val s = activeSession.value ?: return false
        return s.isProjectLocked && (
            s.status == SurveyStatus.RECORDING ||
                s.status == SurveyStatus.PAUSED ||
                s.status == SurveyStatus.READY_TO_RESUME ||
                s.status == SurveyStatus.INTERRUPTED
            )
    }

    /**
     * Returns true whenever a survey session is active or paused (calibration bypass MUST apply).
     */
    fun isSurveyModeActive(): Boolean {
        val s = activeSession.value ?: return false
        return s.status == SurveyStatus.RECORDING ||
            s.status == SurveyStatus.PAUSED ||
            s.status == SurveyStatus.READY_TO_RESUME ||
            s.status == SurveyStatus.INTERRUPTED
    }

    fun updateSurveySettings(settings: SurveySettings) {
        _surveySettings.value = settings.copy(
            maxGpsAccuracyMetres = settings.maxGpsAccuracyMetres.coerceIn(5f, 25f),
            maxJointSearchRadiusMetres = settings.maxJointSearchRadiusMetres.coerceIn(20.0, SmartDynamicSurveyJointEngine.MAX_RECONNECTION_RADIUS_M)
        )
    }

    fun clearProjectUnavailableError() {
        _projectUnavailableError.value = null
    }

    /**
     * Pauses the active survey safely if the locked project/KMZ becomes unavailable.
     * NEVER switches silently to another project.
     */
    suspend fun pauseDueToUnavailableProject(reason: String) = withContext(Dispatchers.IO) {
        val current = activeSession.value ?: return@withContext
        _projectUnavailableError.value = reason
        if (current.status == SurveyStatus.RECORDING) {
            gpsQualityFilter.setRecordingState(CentrelineRecordingState.PAUSED)
            _trackingTelemetry.value = gpsQualityFilter.snapshotTelemetry()
            repository.updateSession(current.copy(status = SurveyStatus.PAUSED))
            com.example.voice.CtecsVoiceManager.speak(
                context = context,
                text = "Survey paused. $reason",
                priority = com.example.model.VoicePriority.CRITICAL,
                sourceModule = "survey",
                dedupKey = "survey_project_unavailable",
                cooldownMs = 10_000L,
                replaceCategoryKey = "survey_status"
            )
        }
    }

    private fun ensureFilterSyncedWithSession(session: SurveySession) {
        synchronized(stateLock) {
            if (trackedSessionId != session.id) {
                trackedSessionId = session.id
                trackedDistanceMetres = session.totalDistanceTravelledMetres
                val seedPt = if (session.lastLatitude != null && session.lastLongitude != null) {
                    GeoPoint(session.lastLatitude, session.lastLongitude, session.lastAltitude ?: 0.0)
                } else null
                lastAcceptedPoint = seedPt
                lastAcceptedTimestampMs = 0L
                gpsQualityFilter.reset(
                    seedPoint = seedPt,
                    seedTimestampMs = 0L,
                    seedBearingDeg = session.lastBearing?.toDouble()
                )
                gpsQualityFilter.setRecordingState(
                    if (session.status == SurveyStatus.RECORDING) CentrelineRecordingState.RECORDING
                    else CentrelineRecordingState.STOPPED
                )
                _trackingTelemetry.value = gpsQualityFilter.snapshotTelemetry()
                if (session.isProjectLocked) {
                    _lockedProjectInfo.value = LockedSurveyProjectInfo(
                        projectId = session.lockedProjectId,
                        projectName = session.lockedProjectName.ifBlank { session.projectName },
                        routeId = session.lockedRouteId,
                        kmzFileName = session.lockedKmzFileName,
                        originalChainageRefMetres = session.originalChainageRefMetres,
                        isLocked = true
                    )
                }
            }
        }
    }

    suspend fun startNewSurvey(session: SurveySession): SurveySession = withContext(Dispatchers.IO) {
        val lockedSession = session.copy(
            status = SurveyStatus.RECORDING,
            lockedProjectId = session.lockedProjectId,
            lockedProjectName = session.lockedProjectName.ifBlank { session.projectName },
            lockedRouteId = session.lockedRouteId,
            lockedKmzFileName = session.lockedKmzFileName,
            originalChainageRefMetres = session.originalChainageRefMetres.takeIf { it != 0L } ?: session.startChainageMetres,
            isProjectLocked = true,
            jointStatus = if (_surveySettings.value.autoJointEnabled) DynamicJointStatus.SEARCHING.name else DynamicJointStatus.IDLE.name,
            jointConnectionMode = JointConnectionMode.NONE.name,
            pendingJointReview = false
        )
        val created = repository.createNewSession(lockedSession)
        synchronized(stateLock) {
            trackedSessionId = created.id
            trackedDistanceMetres = 0.0
            lastAcceptedPoint = null
            lastAcceptedTimestampMs = 0L
            gpsQualityFilter.reset()
            gpsQualityFilter.setRecordingState(CentrelineRecordingState.RECORDING)
            _trackingTelemetry.value = gpsQualityFilter.snapshotTelemetry()
        }
        _lockedProjectInfo.value = LockedSurveyProjectInfo(
            projectId = created.lockedProjectId,
            projectName = created.lockedProjectName.ifBlank { created.projectName },
            routeId = created.lockedRouteId,
            kmzFileName = created.lockedKmzFileName,
            originalChainageRefMetres = created.originalChainageRefMetres,
            isLocked = true
        )
        _projectUnavailableError.value = null
        _relocationPrompt.value = null
        _directionReversalPrompt.value = null
        _checkpointPrompt.value = null
        _endingChainageReachedPrompt.value = false
        _activeJointMetadata.value = null
        _mergedMasterCentreline.value = emptyList()
        lastJointDetectionResult = null
        jointAttemptedForSessionId = null
        _livePreciseChainageMillimetres.value = created.originalChainageRefMetres * Chainage.MILLIMETRES_PER_METRE

        // Load previous surveys belonging STRICTLY to the locked project for Smart Dynamic Joint search
        if (_surveySettings.value.autoJointEnabled) {
            _jointStatus.value = DynamicJointStatus.SEARCHING
            _jointStatusMessage.value = "Searching previous surveys in locked project..."
            val sameProjectSessions = repository.getSessionsForProjectSync(
                lockedProjectId = created.lockedProjectId,
                lockedRouteId = created.lockedRouteId,
                excludeSessionId = created.id
            )
            val tracks = sameProjectSessions.mapNotNull { prev ->
                val pts = repository.getPointsSync(prev.id)
                if (pts.size >= 2) ExistingSurveyTrack(session = prev, points = pts) else null
            }
            cachedSameProjectTracks = tracks
            if (tracks.isEmpty()) {
                _jointStatus.value = DynamicJointStatus.IDLE
                _jointStatusMessage.value = "First survey in locked project"
            }
        } else {
            cachedSameProjectTracks = emptyList()
            _jointStatus.value = DynamicJointStatus.IDLE
            _jointStatusMessage.value = "Auto-joint disabled"
        }
        com.example.voice.CtecsVoiceManager.speak(
            context = context,
            text = com.example.model.VoiceAnnouncementFormatter.formatSurveyEvent(
                "Survey started",
                Chainage.fromMetres(created.startChainageMetres).format()
            ),
            priority = com.example.model.VoicePriority.SURVEY_CAMERA,
            sourceModule = "survey",
            dedupKey = "survey_start_${created.id}",
            replaceCategoryKey = "survey_status"
        )
        created
    }

    suspend fun pauseSurvey() = withContext(Dispatchers.IO) {
        val current = activeSession.value ?: return@withContext
        val updated = current.copy(status = SurveyStatus.PAUSED)
        gpsQualityFilter.setRecordingState(CentrelineRecordingState.PAUSED)
        _trackingTelemetry.value = gpsQualityFilter.snapshotTelemetry()
        repository.updateSession(updated)
        com.example.voice.CtecsVoiceManager.speak(
            context = context,
            text = com.example.model.VoiceAnnouncementFormatter.formatSurveyEvent(
                "Survey paused",
                Chainage.fromMetres(updated.currentChainageMetres).format()
            ),
            priority = com.example.model.VoicePriority.SURVEY_CAMERA,
            sourceModule = "survey",
            dedupKey = "survey_pause_${updated.id}_${updated.currentChainageMetres}",
            replaceCategoryKey = "survey_status"
        )
    }

    fun requestResumeSurvey(currentGps: GeoPoint?) {
        val current = activeSession.value ?: return
        val lastLat = current.lastLatitude
        val lastLng = current.lastLongitude

        if (currentGps != null && lastLat != null && lastLng != null) {
            val lastPoint = GeoPoint(lastLat, lastLng, current.lastAltitude ?: 0.0)
            val dist = GeoUtils.distanceMetres(lastPoint, currentGps)
            if (dist > 40.0) {
                val bearing = GeoUtils.bearingDegrees(lastPoint, currentGps)
                _relocationPrompt.value = RelocationState(
                    lastPoint = lastPoint,
                    currentPoint = currentGps,
                    distanceM = dist,
                    bearingDeg = bearing
                )
                return
            }
        }

        // Distance <= 40m or no previous point, resume directly
        gpsQualityFilter.setRecordingState(CentrelineRecordingState.RECORDING)
        _trackingTelemetry.value = gpsQualityFilter.snapshotTelemetry()
        scope.launch(Dispatchers.IO) {
            repository.updateSession(current.copy(status = SurveyStatus.RECORDING))
        }
        com.example.voice.CtecsVoiceManager.speak(
            context = context,
            text = com.example.model.VoiceAnnouncementFormatter.formatSurveyEvent(
                "Survey resumed",
                Chainage.fromMetres(current.currentChainageMetres).format()
            ),
            priority = com.example.model.VoicePriority.SURVEY_CAMERA,
            sourceModule = "survey",
            dedupKey = "survey_resume_${current.id}_${current.currentChainageMetres}",
            replaceCategoryKey = "survey_status"
        )
    }

    fun resolveRelocation(startNewSegment: Boolean) {
        val current = activeSession.value ?: return
        val prompt = _relocationPrompt.value
        _relocationPrompt.value = null

        scope.launch(Dispatchers.IO) {
            val updated = if (startNewSegment) {
                val newPt = prompt?.currentPoint
                synchronized(stateLock) {
                    lastAcceptedPoint = newPt
                    lastAcceptedTimestampMs = 0L
                    gpsQualityFilter.reset(seedPoint = newPt, seedTimestampMs = 0L)
                    gpsQualityFilter.setRecordingState(CentrelineRecordingState.RECORDING)
                    _trackingTelemetry.value = gpsQualityFilter.snapshotTelemetry()
                }
                current.copy(
                    status = SurveyStatus.RECORDING,
                    currentSegmentIndex = current.currentSegmentIndex + 1,
                    lastLatitude = newPt?.latitude ?: current.lastLatitude,
                    lastLongitude = newPt?.longitude ?: current.lastLongitude,
                    lastAltitude = newPt?.altitude ?: current.lastAltitude
                )
            } else {
                gpsQualityFilter.setRecordingState(CentrelineRecordingState.RECORDING)
                _trackingTelemetry.value = gpsQualityFilter.snapshotTelemetry()
                current.copy(status = SurveyStatus.RECORDING)
            }
            repository.updateSession(updated)
        }
    }

    fun resolveDirectionReversal(pauseSurvey: Boolean, acceptNewDirection: Boolean) {
        val prompt = _directionReversalPrompt.value
        _directionReversalPrompt.value = null
        if (pauseSurvey) {
            scope.launch(Dispatchers.IO) { pauseSurvey() }
            return
        }
        gpsQualityFilter.acknowledgeDirectionReversal(
            keepOriginalDirection = !acceptNewDirection,
            newBearingDeg = if (acceptNewDirection) prompt?.newHeadingDeg?.toDouble() else null
        )
        _trackingTelemetry.value = gpsQualityFilter.snapshotTelemetry()
    }

    fun dismissRelocation() {
        _relocationPrompt.value = null
    }

    suspend fun stopSurvey(): SurveySession? = withContext(Dispatchers.IO) {
        val current = activeSession.value ?: return@withContext null
        _checkpointPrompt.value = null
        _directionReversalPrompt.value = null
        _endingChainageReachedPrompt.value = false
        _livePreciseChainageMillimetres.value = null
        val finalDist = synchronized(stateLock) {
            if (trackedSessionId == current.id) maxOf(current.totalDistanceTravelledMetres, trackedDistanceMetres)
            else current.totalDistanceTravelledMetres
        }
        gpsQualityFilter.setRecordingState(CentrelineRecordingState.STOPPED)
        _trackingTelemetry.value = gpsQualityFilter.snapshotTelemetry()

        // Final transactional Smart Dynamic Joint reconciliation & single master centreline build
        val allNewPoints = repository.getPointsSync(current.id)
        var finalJointStatus = current.jointStatus
        var finalJointMode = current.jointConnectionMode
        var finalParentId = current.parentSurveyId
        var finalJointJson = current.jointMetadataJson
        var finalPendingReview = current.pendingJointReview
        var finalMasterCount = current.reconciledMasterCount

        val detection = lastJointDetectionResult
        if (_surveySettings.value.autoJointEnabled && detection != null && allNewPoints.size >= 2) {
            _jointStatus.value = DynamicJointStatus.OVERLAP_RECONCILIATION
            _jointStatusMessage.value = "Reconciling master centreline..."
            val mergeResult = SmartDynamicSurveyJointEngine.mergeIntoMasterCentreline(
                newSession = current,
                newRawPoints = allNewPoints,
                detection = detection
            )
            finalJointStatus = mergeResult.status.name
            finalJointMode = mergeResult.connectionMode.name
            finalParentId = mergeResult.metadata.parentSessionId
            finalJointJson = mergeResult.metadata.toJsonString()
            finalPendingReview = mergeResult.requiresUserReview
            finalMasterCount = mergeResult.masterCentrelinePoints.size
            _mergedMasterCentreline.value = mergeResult.masterCentrelinePoints
            _activeJointMetadata.value = mergeResult.metadata
            _jointStatus.value = mergeResult.status
            _jointStatusMessage.value = mergeResult.reason
        } else if (allNewPoints.isNotEmpty()) {
            val standalone = SurveyGeometryEngine.buildCentrelinePipelineResult(
                points = allNewPoints,
                offsetDistanceM = current.centrelineOffsetMetres,
                offsetSide = current.offsetSide
            )
            _mergedMasterCentreline.value = standalone.centrelinePoints
            finalMasterCount = standalone.centrelinePoints.size
        }

        val completedAt = System.currentTimeMillis()
        // Safe project unlock happens ONLY after survey data is finalized & persisted
        val finalized = current.copy(
            status = SurveyStatus.COMPLETED,
            totalDistanceTravelledMetres = finalDist,
            isProjectLocked = false,
            parentSurveyId = finalParentId,
            jointStatus = finalJointStatus,
            jointConnectionMode = finalJointMode,
            jointMetadataJson = finalJointJson,
            pendingJointReview = finalPendingReview,
            reconciledMasterCount = finalMasterCount,
            updatedAt = completedAt
        )
        repository.updateSession(finalized)
        _lockedProjectInfo.value = _lockedProjectInfo.value?.copy(isLocked = false)
        cachedSameProjectTracks = emptyList()
        lastJointDetectionResult = null
        jointAttemptedForSessionId = null
        runCatching {
            val elapsedMs = (completedAt - current.createdAt).coerceAtLeast(0L)
            if (elapsedMs > 0L) {
                com.example.analytics.LocalUsageAnalyticsStore.getInstance(context)
                    .recordSurveyDuration(elapsedMs)
            }
        }
        com.example.voice.CtecsVoiceManager.speak(
            context = context,
            text = com.example.model.VoiceAnnouncementFormatter.formatSurveyEvent(
                "Survey stopped and saved",
                Chainage.fromMetres(finalized.currentChainageMetres).format()
            ),
            priority = com.example.model.VoicePriority.SURVEY_CAMERA,
            sourceModule = "survey",
            dedupKey = "survey_stop_${finalized.id}",
            replaceCategoryKey = "survey_status"
        )
        finalized
    }

    fun processLocationUpdate(
        point: GeoPoint,
        accuracy: Float,
        speedMps: Float,
        bearing: Float,
        centralizedChainageMetres: Long? = null,
        centralizedPreciseMillimetres: Long? = null,
        timestampMs: Long = System.currentTimeMillis(),
        hasBearing: Boolean = bearing.isFinite() && bearing != 0f,
        isAlignmentLocked: Boolean? = null
    ) {
        val session = activeSession.value ?: return
        if (session.status != SurveyStatus.RECORDING) {
            gpsQualityFilter.setRecordingState(
                if (session.status == SurveyStatus.PAUSED) CentrelineRecordingState.PAUSED
                else CentrelineRecordingState.STOPPED
            )
            _trackingTelemetry.value = gpsQualityFilter.snapshotTelemetry()
            return
        }

        ensureFilterSyncedWithSession(session)

        if (isAlignmentLocked != null) {
            gpsQualityFilter.updateAlignmentLockState(
                if (isAlignmentLocked) AlignmentLockState.LOCKED else AlignmentLockState.FREE_SURVEY
            )
        }

        val effectiveTs = if (timestampMs > 0L) timestampMs else System.currentTimeMillis()
        val decision = gpsQualityFilter.evaluate(
            rawPoint = point,
            accuracy = accuracy,
            speedMps = speedMps,
            bearingDeg = bearing,
            timestampMs = effectiveTs,
            hasBearing = hasBearing
        )
        _trackingTelemetry.value = gpsQualityFilter.snapshotTelemetry()

        if (decision.triggerDirectionReversalAlert) {
            _directionReversalPrompt.value = DirectionReversalState(
                distanceReversedM = decision.reversalDistanceMetres,
                newHeadingDeg = bearing,
                currentPoint = point
            )
        }

        if (!decision.accepted) {
            return
        }

        val acceptedPt = decision.filteredPoint
        val (newTotalDist, isRelocationBoundaryPoint) = synchronized(stateLock) {
            val prevAccepted = lastAcceptedPoint
            val updatedDist = trackedDistanceMetres + decision.stepDistanceMetres
            val isBoundary = (session.currentSegmentIndex > 0 && prevAccepted == null)
            lastAcceptedPoint = acceptedPt
            lastAcceptedTimestampMs = effectiveTs
            trackedDistanceMetres = updatedDist
            updatedDist to isBoundary
        }

        val sessionSnapshot = session
        scope.launch(Dispatchers.IO) {
            writeMutex.withLock {
                val latestSession = activeSession.value?.takeIf { it.id == sessionSnapshot.id } ?: sessionSnapshot

                // SURVEY MODE ISOLATION: COMPLETELY BYPASS ALL CHAINAGE CORRECTION CALIBRATIONS!
                // Never read saved calibrations, never apply calibration offsets, never apply other projects' adjustments.
                // Always use the original locked project chainage reference (or raw uncalibrated KMZ reference if passed).
                val useRawCentralized = (centralizedPreciseMillimetres != null || centralizedChainageMetres != null)
                val calculatedChainage = if (useRawCentralized) {
                    centralizedChainageMetres ?: Chainage.millimetresToRoundedMetres(centralizedPreciseMillimetres!!)
                } else {
                    SurveyGeometryEngine.calculateChainageMetres(
                        startChainageMetres = latestSession.originalChainageRefMetres.takeIf { it != 0L } ?: latestSession.startChainageMetres,
                        distanceTravelledM = newTotalDist,
                        direction = latestSession.direction,
                        calibrations = emptyList() // STRICT: ZERO calibration in Survey Mode!
                    )
                }
                _livePreciseChainageMillimetres.value = if (useRawCentralized) {
                    centralizedPreciseMillimetres ?: (calculatedChainage * Chainage.MILLIMETRES_PER_METRE)
                } else {
                    calculatedChainage * Chainage.MILLIMETRES_PER_METRE
                }

                // Live Smart Dynamic Survey Joint detection (strictly same-project, max 200 m)
                if (_surveySettings.value.autoJointEnabled &&
                    cachedSameProjectTracks.isNotEmpty() &&
                    jointAttemptedForSessionId != latestSession.id &&
                    newTotalDist >= 3.0
                ) {
                    _jointStatus.value = DynamicJointStatus.MATCHING
                    val det = SmartDynamicSurveyJointEngine.detectBestJoint(
                        lockedProjectId = latestSession.lockedProjectId,
                        lockedRouteId = latestSession.lockedRouteId,
                        currentPoint = acceptedPt,
                        currentAccuracyM = accuracy,
                        travelHeadingDeg = bearing,
                        hasReliableHeading = hasBearing || speedMps >= 1.2f,
                        surveyDirection = latestSession.direction,
                        candidateTracks = cachedSameProjectTracks,
                        maxSearchRadiusM = _surveySettings.value.maxJointSearchRadiusMetres,
                        maxAllowedAccuracyM = _surveySettings.value.maxGpsAccuracyMetres
                    )
                    if (det.status != DynamicJointStatus.MATCHING) {
                        jointAttemptedForSessionId = latestSession.id
                        lastJointDetectionResult = det
                        _jointStatus.value = det.status
                        _jointStatusMessage.value = det.reason
                        if (det.candidate != null) {
                            _activeJointMetadata.value = DynamicJointMetadata(
                                parentSessionId = det.candidate.parentTrack.session.id,
                                childSessionId = latestSession.id,
                                lockedProjectId = latestSession.lockedProjectId,
                                connectionMode = det.mode,
                                jointStatus = det.status,
                                anchorLatitude = det.candidate.closestPoint.latitude,
                                anchorLongitude = det.candidate.closestPoint.longitude,
                                distanceToAnchorMetres = det.candidate.distanceMetres,
                                headingDeltaDeg = det.candidate.headingDeltaDeg,
                                mergedStartChainageMetres = det.candidate.parentTrack.session.startChainageMetres,
                                mergedEndChainageMetres = calculatedChainage,
                                reconciliationNotes = det.reason,
                                requiresUserReview = det.requiresUserReview
                            )
                        }
                    }
                }

                val surveyPoint = SurveyPoint(
                    sessionId = latestSession.id,
                    segmentIndex = latestSession.currentSegmentIndex,
                    latitude = acceptedPt.latitude,
                    longitude = acceptedPt.longitude,
                    altitude = acceptedPt.altitude,
                    accuracy = accuracy,
                    speedMps = speedMps,
                    bearing = bearing,
                    calculatedChainageMetres = calculatedChainage,
                    offsetMetres = latestSession.centrelineOffsetMetres,
                    offsetSide = latestSession.offsetSide.name,
                    roadSide = latestSession.roadSide.name,
                    lane = latestSession.displayLaneName,
                    timestamp = effectiveTs,
                    isRelocationBoundary = isRelocationBoundaryPoint
                )

                repository.savePoint(surveyPoint)

                val detSnap = lastJointDetectionResult
                val updatedSession = latestSession.copy(
                    currentChainageMetres = calculatedChainage,
                    totalDistanceTravelledMetres = newTotalDist,
                    lastLatitude = acceptedPt.latitude,
                    lastLongitude = acceptedPt.longitude,
                    lastAltitude = acceptedPt.altitude,
                    lastSpeedMps = speedMps,
                    lastBearing = bearing,
                    lastAccuracy = accuracy,
                    jointStatus = _jointStatus.value.name,
                    jointConnectionMode = (detSnap?.mode ?: JointConnectionMode.NONE).name,
                    parentSurveyId = detSnap?.candidate?.parentTrack?.session?.id ?: latestSession.parentSurveyId,
                    pendingJointReview = detSnap?.requiresUserReview ?: latestSession.pendingJointReview,
                    updatedAt = effectiveTs
                )
                repository.updateSession(updatedSession)

                // Configurable Chainage Confirmation Checkpoint Trigger
                val interval = latestSession.confirmationIntervalMetres
                if (interval != null && interval > 0 && _checkpointPrompt.value == null) {
                    val nextCheckpointDist = (((latestSession.lastConfirmedDistanceM / interval).toLong() + 1) * interval).toDouble()
                    if (newTotalDist >= nextCheckpointDist) {
                        val checkpointCh = when (latestSession.direction) {
                            SurveyDirection.INCREASING -> latestSession.startChainageMetres + nextCheckpointDist.toLong()
                            SurveyDirection.DECREASING -> latestSession.startChainageMetres - nextCheckpointDist.toLong()
                            SurveyDirection.CUSTOM -> latestSession.startChainageMetres + nextCheckpointDist.toLong()
                        }
                        _checkpointPrompt.value = CheckpointPrompt(
                            checkpointIndex = (nextCheckpointDist / interval).toInt(),
                            targetDistanceM = nextCheckpointDist,
                            calculatedChainageMetres = calculatedChainage,
                            checkpointChainageMetres = checkpointCh,
                            totalSurveyedDistanceM = newTotalDist,
                            roadSide = latestSession.roadSide.label,
                            lane = latestSession.displayLaneName,
                            currentGps = acceptedPt
                        )
                        com.example.voice.CtecsVoiceManager.speak(
                            context = context,
                            text = com.example.model.VoiceAnnouncementFormatter.formatSurveyEvent(
                                "Survey checkpoint reached",
                                Chainage.fromMetres(checkpointCh).format()
                            ),
                            priority = com.example.model.VoicePriority.MILESTONE,
                            sourceModule = "survey",
                            dedupKey = "survey_cp_${latestSession.id}_$checkpointCh",
                            cooldownMs = 10_000L,
                            replaceCategoryKey = "survey_checkpoint",
                            gpsTimestampMs = effectiveTs
                        )
                    }
                }

                // Planned Ending Chainage Reached Check (never auto-stops!)
                val plannedEnd = latestSession.plannedEndChainageMetres
                if (plannedEnd != null && !_endingChainageReachedPrompt.value) {
                    val reached = when (latestSession.direction) {
                        SurveyDirection.INCREASING -> calculatedChainage >= plannedEnd
                        SurveyDirection.DECREASING -> calculatedChainage <= plannedEnd
                        SurveyDirection.CUSTOM -> abs(calculatedChainage - latestSession.startChainageMetres) >=
                            abs(plannedEnd - latestSession.startChainageMetres)
                    }
                    if (reached) {
                        _endingChainageReachedPrompt.value = true
                        com.example.voice.CtecsVoiceManager.speak(
                            context = context,
                            text = com.example.model.VoiceAnnouncementFormatter.formatSurveyEvent(
                                "Planned ending chainage reached",
                                Chainage.fromMetres(plannedEnd).format()
                            ),
                            priority = com.example.model.VoicePriority.CRITICAL,
                            sourceModule = "survey",
                            dedupKey = "survey_end_${latestSession.id}_$plannedEnd",
                            cooldownMs = 15_000L,
                            replaceCategoryKey = "survey_ending",
                            gpsTimestampMs = effectiveTs
                        )
                    }
                }
            }
        }
    }

    private fun rawUncalibratedChainageMetres(session: SurveySession, distanceM: Double): Long {
        return when (session.direction) {
            SurveyDirection.INCREASING -> session.startChainageMetres + distanceM.toLong()
            SurveyDirection.DECREASING -> session.startChainageMetres - distanceM.toLong()
            SurveyDirection.CUSTOM -> session.startChainageMetres + distanceM.toLong()
        }
    }

    /**
     * Confirms distance checkpoint in Survey Mode.
     * SURVEY MODE ISOLATION: Never applies or modifies Chainage Correction Calibration records.
     * Always maintains the locked project's original chainage reference.
     */
    suspend fun confirmCheckpoint(
        prompt: CheckpointPrompt,
        correctedChainageMetres: Long? = null
    ) = withContext(Dispatchers.IO) {
        val session = activeSession.value ?: return@withContext
        _checkpointPrompt.value = null

        val effectiveTargetDist = prompt.targetDistanceM
        val rawCh = rawUncalibratedChainageMetres(session, session.totalDistanceTravelledMetres)

        val updated = session.copy(
            currentChainageMetres = rawCh,
            lastConfirmedDistanceM = effectiveTargetDist,
            updatedAt = System.currentTimeMillis()
        )
        repository.updateSession(updated)
    }

    fun dismissEndingChainagePrompt() {
        _endingChainageReachedPrompt.value = false
    }

    suspend fun updateRoadSide(newSide: RoadSide) = withContext(Dispatchers.IO) {
        val session = activeSession.value ?: return@withContext
        val newOffsetSide = newSide.toOffsetSide()
        val updated = session.copy(
            roadSide = newSide,
            offsetSide = newOffsetSide,
            updatedAt = System.currentTimeMillis()
        )
        repository.updateSession(updated)
    }

    suspend fun updateLane(newLane: SurveyLane, customLaneName: String = "") = withContext(Dispatchers.IO) {
        val session = activeSession.value ?: return@withContext
        val newOffsetM = if (newLane != SurveyLane.CUSTOM && newLane != SurveyLane.AUTO) newLane.defaultOffsetMetres else session.centrelineOffsetMetres
        val updated = session.copy(
            lane = newLane,
            customLaneName = customLaneName,
            centrelineOffsetMetres = newOffsetM,
            updatedAt = System.currentTimeMillis()
        )
        repository.updateSession(updated)
    }

    suspend fun updateConfirmationInterval(newIntervalM: Long?) = withContext(Dispatchers.IO) {
        val session = activeSession.value ?: return@withContext
        val updated = session.copy(
            confirmationIntervalMetres = newIntervalM,
            updatedAt = System.currentTimeMillis()
        )
        repository.updateSession(updated)
    }

    suspend fun updatePlannedEndChainage(plannedEndM: Long?) = withContext(Dispatchers.IO) {
        val session = activeSession.value ?: return@withContext
        val updated = session.copy(
            plannedEndChainageMetres = plannedEndM,
            updatedAt = System.currentTimeMillis()
        )
        repository.updateSession(updated)
    }

    suspend fun addKmStoneMarker(
        point: GeoPoint,
        accuracy: Float,
        markerType: KmMarkerType,
        confirmedChainageMetres: Long? = null,
        notes: String = ""
    ): SurveyMarker = withContext(Dispatchers.IO) {
        val session = activeSession.value ?: throw IllegalStateException("No active survey session")
        val effectivePreciseMm = _livePreciseChainageMillimetres.value
            ?: (rawUncalibratedChainageMetres(session, session.totalDistanceTravelledMetres) * Chainage.MILLIMETRES_PER_METRE)
        val effectiveChainage = Chainage.millimetresToRoundedMetres(effectivePreciseMm)

        // SURVEY MODE ISOLATION: Record KM stone observation strictly against original chainage reference.
        // Never write calibration overrides or alter saved calibration records.
        val noteSuffix = if (confirmedChainageMetres != null && confirmedChainageMetres != effectiveChainage) {
            val obsLabel = Chainage(confirmedChainageMetres).format()
            if (notes.isBlank()) "Observed stone: $obsLabel (calibration disabled in Survey Mode)"
            else "$notes | Observed stone: $obsLabel (calibration disabled)"
        } else {
            notes
        }

        val marker = SurveyMarker(
            sessionId = session.id,
            chainageMetres = effectiveChainage,
            displayChainage = Chainage.formatStandardFromMillimetres(effectivePreciseMm),
            latitude = point.latitude,
            longitude = point.longitude,
            altitude = point.altitude,
            accuracy = accuracy,
            markerType = markerType,
            roadSide = session.roadSide.name,
            lane = session.displayLaneName,
            direction = session.direction.label,
            offsetMetres = session.centrelineOffsetMetres,
            offsetSide = session.offsetSide.name,
            isManuallyCalibrated = false,
            timestamp = System.currentTimeMillis(),
            notes = noteSuffix
        )

        repository.saveMarker(marker)
        marker
    }

    suspend fun updateCentrelineOffset(newOffsetM: Double, newSide: OffsetSide, isAuto: Boolean = false) = withContext(Dispatchers.IO) {
        val session = activeSession.value ?: return@withContext
        val updated = session.copy(
            centrelineOffsetMetres = newOffsetM,
            offsetSide = newSide,
            isOffsetAuto = isAuto,
            updatedAt = System.currentTimeMillis()
        )
        repository.updateSession(updated)
    }

    suspend fun updateSessionMetadata(
        name: String,
        highwayName: String,
        stretchName: String,
        startChainageMetres: Long,
        plannedEndChainageMetres: Long? = activeSession.value?.plannedEndChainageMetres,
        direction: SurveyDirection = activeSession.value?.direction ?: SurveyDirection.INCREASING,
        roadSide: RoadSide = activeSession.value?.roadSide ?: RoadSide.RHS,
        lane: SurveyLane = activeSession.value?.lane ?: SurveyLane.FAST,
        customLaneName: String = activeSession.value?.customLaneName ?: "",
        confirmationIntervalMetres: Long? = activeSession.value?.confirmationIntervalMetres
    ) = withContext(Dispatchers.IO) {
        val session = activeSession.value ?: return@withContext
        val updated = session.copy(
            name = name,
            highwayName = highwayName,
            stretchName = stretchName,
            startChainageMetres = startChainageMetres,
            plannedEndChainageMetres = plannedEndChainageMetres,
            direction = direction,
            roadSide = roadSide,
            offsetSide = roadSide.toOffsetSide(),
            lane = lane,
            customLaneName = customLaneName,
            confirmationIntervalMetres = confirmationIntervalMetres,
            updatedAt = System.currentTimeMillis()
        )
        repository.updateSession(updated)
    }

    suspend fun deleteMarker(markerId: String) = withContext(Dispatchers.IO) {
        repository.deleteMarker(markerId)
    }

    suspend fun updateMarker(marker: SurveyMarker) = withContext(Dispatchers.IO) {
        repository.updateMarker(marker)
    }

    fun resumeExistingSession(session: SurveySession) {
        synchronized(stateLock) {
            trackedSessionId = session.id
            trackedDistanceMetres = session.totalDistanceTravelledMetres
            val seedPt = if (session.lastLatitude != null && session.lastLongitude != null) {
                GeoPoint(session.lastLatitude, session.lastLongitude, session.lastAltitude ?: 0.0)
            } else null
            lastAcceptedPoint = seedPt
            lastAcceptedTimestampMs = 0L
            gpsQualityFilter.reset(
                seedPoint = seedPt,
                seedTimestampMs = 0L,
                seedBearingDeg = session.lastBearing?.toDouble()
            )
            gpsQualityFilter.setRecordingState(CentrelineRecordingState.PAUSED)
            _trackingTelemetry.value = gpsQualityFilter.snapshotTelemetry()
        }
        scope.launch(Dispatchers.IO) {
            val locked = session.lockedProjectId.isNotBlank() || session.lockedRouteId.isNotBlank()
            val toResume = session.copy(
                status = SurveyStatus.READY_TO_RESUME,
                isProjectLocked = locked,
                updatedAt = System.currentTimeMillis()
            )
            if (locked) {
                _lockedProjectInfo.value = LockedSurveyProjectInfo(
                    projectId = toResume.lockedProjectId,
                    projectName = toResume.lockedProjectName.ifBlank { toResume.projectName },
                    routeId = toResume.lockedRouteId,
                    kmzFileName = toResume.lockedKmzFileName,
                    originalChainageRefMetres = toResume.originalChainageRefMetres.takeIf { it != 0L } ?: toResume.startChainageMetres,
                    isLocked = true
                )
            }
            repository.updateSession(toResume)
            repository.setActiveSession(toResume)
        }
    }
}
