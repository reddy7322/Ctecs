package com.example.ui

import android.app.Application
import android.content.ContentValues
import android.content.IntentSender
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.example.backup.BackupCategory
import com.example.backup.BackupExportResult
import com.example.backup.BackupHistoryItem
import com.example.backup.BackupPreviewInfo
import com.example.backup.BackupRestoreReport
import com.example.backup.RestoreMode
import com.example.backup.SettingsBackupManager
import com.example.camera.CameraBrightnessEngine
import com.example.data.AppDatabase
import com.example.data.MediaDeleteResult
import com.example.data.PhotoRecordEntity
import com.example.data.PhotoRepository
import com.example.data.PreferencesManager
import com.example.data.RouteEntity
import com.example.data.RouteRepository
import com.example.geo.ChainageMatcher
import com.example.geo.KmzCalibrationEngine
import com.example.geo.StuckChainageMonitor
import com.example.location.LocationState
import com.example.location.LocationStatus
import com.example.location.LocationTracker
import com.example.model.CaptureSnapshot
import com.example.model.Chainage
import com.example.model.ChainageCardRefreshState
import com.example.model.ChainageMatchResult
import com.example.model.ChainageSource
import com.example.model.CameraMode
import com.example.model.DefinedProject
import com.example.model.GeoPoint
import com.example.model.HomeScreensaverSettings
import com.example.model.KmzCalibrationCoverageStatus
import com.example.model.KmzManualCalibration
import com.example.model.LastReliableChainageSnapshot
import com.example.navigation.CtecsNavigationTelemetryHub
import com.example.navigation.LockScreenNavigationService
import com.example.model.MiniMapOrientationMode
import com.example.model.MiniMapStyle
import com.example.model.OverlayConfig
import com.example.model.ProjectProfile
import com.example.model.RoadSide
import com.example.model.RouteData
import com.example.model.ScreensaverDisplayMode
import com.example.model.SpeedUnit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AppTab(val label: String) {
    HOME("Home"),
    CAMERA("Camera"),
    PHOTOS("Photos"),
    PROJECTS("Projects"),
    ROUTES("Routes"),
    SURVEY("Survey"),
    HIGHWAY_TOOLS("Tools"),
    SMART_NOTES("Notes"),
    WEATHER("Weather"),
    SETTINGS("Settings")
}

sealed class UiMessage {
    data class Success(val message: String) : UiMessage()
    data class Error(val message: String) : UiMessage()
    data class Info(val message: String) : UiMessage()
}

enum class ToastType {
    SUCCESS, ERROR, WARNING, INFO, SETTINGS_SAVED, MODE_CHANGE
}

data class ToastMessage(
    val id: String = java.util.UUID.randomUUID().toString(),
    val message: String,
    val type: ToastType = ToastType.INFO,
    val subtitle: String? = null
)

data class PendingMediaDeleteRequest(
    val intentSender: IntentSender,
    val targetPhotos: List<PhotoRecordEntity>,
    val pendingUris: List<Uri>,
    val alreadyDeletedPhotos: List<PhotoRecordEntity> = emptyList(),
    val alreadyDeletedPaths: List<String> = emptyList()
)

data class RouteImportProgress(
    val fileName: String,
    val stage: String,
    val percent: Int
)

data class UnsupportedKmlRedirectRequest(
    val fileName: String,
    val stagedFile: java.io.File,
    val report: com.example.parser.KmlValidationReport
)

data class PendingConverterHandoff(
    val file: java.io.File,
    val fileName: String
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val db = AppDatabase.getDatabase(application)
    val preferencesManager = PreferencesManager(application)
    val settingsBackupManager = SettingsBackupManager(application, preferencesManager)
    val routeRepository = RouteRepository(application, db.routeDao(), preferencesManager, viewModelScope)
    val photoRepository = PhotoRepository(application, db.photoRecordDao())
    val smartHighwayRepository = com.example.data.SmartHighwayRepository(
        context = application,
        projectDao = db.highwayProjectDao(),
        activityDao = db.smartActivityDao(),
        qcRecordDao = db.qcRecordDao(),
        reportDao = db.dailyReportRecordDao(),
        scope = viewModelScope
    )
    val surveyRepository = com.example.survey.data.SurveyRepository(db.surveyDao(), viewModelScope)
    val surveyManager = com.example.survey.engine.SurveyManager(application, surveyRepository, viewModelScope)

    // Centralized Project Management System (Single Source of Truth)
    val centralizedProjectRepository = com.example.data.CentralizedProjectRepository.createDefault(application)
    val projectPackageBackupManager = com.example.backup.ProjectPackageBackupManager(
        context = application,
        db = db,
        projectRepository = centralizedProjectRepository
    )

    // Unified Automatic Backup, Cloud Storage & Uninstall Recovery System
    val unifiedBackupCoordinator = com.example.backup.unified.UnifiedBackupCoordinator(
        context = application,
        database = db,
        preferencesManager = preferencesManager,
        projectRepository = centralizedProjectRepository
    )
    val freshInstallRecoveryManager = com.example.backup.unified.FreshInstallRecoveryManager(
        context = application,
        coordinator = unifiedBackupCoordinator
    )

    val managedProjects: StateFlow<List<com.example.model.ManagedProject>> =
        centralizedProjectRepository.projects
    val activeManagedProject: StateFlow<com.example.model.ManagedProject?> =
        centralizedProjectRepository.activeProject

    // Automatic Project Detection & 10 KM Switching Engine (reuses existing LocationTracker & RouteRepository)
    private val autoProjectDetector = com.example.geo.AutoProjectDetector()
    private val _autoProjectSettings = MutableStateFlow(com.example.model.AutoProjectSwitchingSettings())
    val autoProjectSettings: StateFlow<com.example.model.AutoProjectSwitchingSettings> =
        _autoProjectSettings.asStateFlow()
    private val _autoProjectStatus = MutableStateFlow(com.example.model.AutoProjectEvaluationState())
    val autoProjectStatus: StateFlow<com.example.model.AutoProjectEvaluationState> =
        _autoProjectStatus.asStateFlow()
    private val autoProjectSwitchInFlight = java.util.concurrent.atomic.AtomicBoolean(false)

    fun updateAutoProjectSwitchingSettings(settings: com.example.model.AutoProjectSwitchingSettings) {
        _autoProjectSettings.value = settings
        if (!settings.enabled) {
            autoProjectDetector.clearManualOverride()
        }
        viewModelScope.launch {
            preferencesManager.updateAutoProjectSwitchingSettings(settings)
            evaluateAutoProjectForLocation(locationTracker.locationState.value)
        }
    }

    private suspend fun evaluateAutoProjectForLocation(loc: LocationState) {
        // SURVEY MODE LOCK: Never automatically switch projects while a survey is active/paused
        if (surveyManager.isSurveyProjectLocked()) return
        if (!autoProjectSwitchInFlight.compareAndSet(false, true)) return
        try {
            val settings = _autoProjectSettings.value
            val activeProject = activeManagedProject.value
            val projects = managedProjects.value.filterNot { it.isArchived }
            val candidates = withContext(Dispatchers.IO) {
                projects.map { proj ->
                    val routeIds = buildList {
                        proj.primaryRouteId?.takeIf { it.isNotBlank() }?.let { add(it) }
                        proj.associatedRouteIds.forEach { rid ->
                            if (rid.isNotBlank() && rid !in this) add(rid)
                        }
                    }
                    val loadedRoutes = mutableListOf<RouteData>()
                    var versionHash = (proj.lastImportedAtMs ?: proj.createdAtMs) * 31L + (proj.selectedAlignmentId?.hashCode()?.toLong() ?: 0L)
                    for (rid in routeIds) {
                        val loaded = routeRepository.loadCachedRouteForDetection(rid) ?: continue
                        val route = loaded.first.let { r ->
                            proj.selectedAlignmentId?.takeIf { it.isNotBlank() }?.let { sel ->
                                r.copy(selectedAlignmentId = sel)
                            } ?: r
                        }
                        loadedRoutes.add(route)
                        versionHash = versionHash * 31L + loaded.second
                    }
                    com.example.geo.AutoProjectCandidate(
                        projectId = proj.id,
                        projectName = proj.name,
                        projectCode = proj.projectCode,
                        routes = loadedRoutes,
                        geometryVersion = versionHash
                    )
                }
            }
            val result = autoProjectDetector.evaluate(
                locationState = loc,
                candidates = candidates,
                activeProjectId = activeProject?.id,
                settings = settings,
                nowMs = System.currentTimeMillis()
            )
            _autoProjectStatus.value = result
            val targetId = result.shouldSwitchToProjectId
            if (!targetId.isNullOrBlank() && targetId != activeProject?.id) {
                val switched = activateManagedProjectSync(targetId, fromAutoSwitch = true)
                if (switched != null) {
                    val label = switched.projectCode.ifBlank { switched.name }
                    showStatusToast(
                        title = "Project switched",
                        subtitle = "$label · Active (within ${settings.detectionRadiusKmLabel})",
                        type = ToastType.INFO
                    )
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("MainViewModel", "Auto project evaluation failed", e)
        } finally {
            autoProjectSwitchInFlight.set(false)
        }
    }

    private val _selectedProjectDashboardId = MutableStateFlow<String?>(null)
    val selectedProjectDashboardId: StateFlow<String?> = _selectedProjectDashboardId.asStateFlow()

    private val _selectedProjectDashboardSection = MutableStateFlow<com.example.model.ProjectDashboardSection?>(null)
    val selectedProjectDashboardSection: StateFlow<com.example.model.ProjectDashboardSection?> =
        _selectedProjectDashboardSection.asStateFlow()

    val allSmartActivities: StateFlow<List<com.example.data.SmartActivityEntity>> =
        db.smartActivityDao().getAllActivities().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val allDailyProjectReports: StateFlow<List<com.example.data.DailyProjectReportEntity>> =
        db.dailyReportRecordDao().getAllReports().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val allSurveySessions: StateFlow<List<com.example.survey.data.SurveySessionEntity>> =
        db.surveyDao().getAllSessions().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    // Interrupted Survey Launch Check
    private val _interruptedSurveySession = MutableStateFlow<com.example.survey.model.SurveySession?>(null)
    val interruptedSurveySession: StateFlow<com.example.survey.model.SurveySession?> = _interruptedSurveySession.asStateFlow()

    fun dismissInterruptedSurveyPrompt() {
        _interruptedSurveySession.value = null
    }

    fun resumeInterruptedSurvey(session: com.example.survey.model.SurveySession) {
        viewModelScope.launch {
            surveyManager.resumeExistingSession(session)
            setTab(AppTab.SURVEY)
            _interruptedSurveySession.value = null
            showToast("Survey resumed at ${session.displayCurrentChainage}", ToastType.SUCCESS)
            com.example.voice.CtecsVoiceManager.speak(
                context = getApplication(),
                text = com.example.model.VoiceAnnouncementFormatter.formatSurveyEvent(
                    "Survey resumed",
                    session.displayCurrentChainage
                ),
                priority = com.example.model.VoicePriority.SURVEY_CAMERA,
                sourceModule = "survey",
                dedupKey = "survey_resume_${session.id}",
                replaceCategoryKey = "survey_status"
            )
        }
    }

    fun discardInterruptedSurvey(session: com.example.survey.model.SurveySession) {
        viewModelScope.launch {
            surveyRepository.updateSession(session.copy(status = com.example.survey.model.SurveyStatus.COMPLETED))
            _interruptedSurveySession.value = null
            showToast("Interrupted survey discarded", ToastType.INFO)
        }
    }

    val locationTracker = CtecsNavigationTelemetryHub.getOrCreateLocationTracker(application)
    val compassTracker = com.example.sensor.CompassAndOrientationTracker(application)
    val appUpdateManager = com.example.update.AppUpdateManager(application)
    val whatsNewManager = com.example.update.WhatsNewManager(application)

    val allProjects = smartHighwayRepository.allProjects.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val allQcRecords = smartHighwayRepository.allQcRecords.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    fun getActivitiesForProjectAndDate(projectId: String, dateString: String) =
        smartHighwayRepository.getActivitiesForProjectAndDate(projectId, dateString)

    suspend fun getActivitiesForProjectAndDateRangeList(projectId: String, startDate: String, endDate: String) =
        smartHighwayRepository.getActivitiesForProjectAndDateRangeList(projectId, startDate, endDate)

    fun getRecordedDatesForProject(projectId: String) =
        smartHighwayRepository.getRecordedDatesForProject(projectId)

    fun getReportsForProject(projectId: String) =
        smartHighwayRepository.getReportsForProject(projectId)

    suspend fun saveSmartActivity(activity: com.example.data.SmartActivityEntity) =
        smartHighwayRepository.saveActivity(activity)

    suspend fun deleteSmartActivity(activity: com.example.data.SmartActivityEntity) =
        smartHighwayRepository.deleteActivity(activity)

    suspend fun saveProject(project: com.example.data.HighwayProjectEntity) =
        smartHighwayRepository.saveProject(project)

    suspend fun saveQcRecord(record: com.example.data.QcRecordEntity): Long {
        val scopedProjectId = record.projectId.trim().let { raw ->
            if (raw.isBlank() || raw == "PRJ-01" || raw == "DEFAULT_PRJ") {
                activeProjectKey()
            } else {
                raw
            }
        }
        return smartHighwayRepository.saveQcRecord(record.copy(projectId = scopedProjectId))
    }

    suspend fun deleteQcRecord(record: com.example.data.QcRecordEntity) =
        smartHighwayRepository.deleteQcRecord(record)

    suspend fun saveDailyProjectReport(report: com.example.data.DailyProjectReportEntity) =
        smartHighwayRepository.saveReport(report)

    val compassState: StateFlow<com.example.sensor.CompassState> = compassTracker.compassState
    val deviceOrientation: StateFlow<com.example.sensor.DeviceOrientation> = compassTracker.deviceOrientation
    val rotationDegrees: StateFlow<Float> = compassTracker.rotationDegrees

    // Single authoritative centralized Map Heading engine (strictly separate from LHS/RHS road-direction engine)
    val mapHeadingManager = com.example.geo.MapHeadingManager()
    val mapHeadingState: StateFlow<com.example.geo.MapHeadingState> = mapHeadingManager.headingState

    private val _currentTab = MutableStateFlow(AppTab.HOME)
    val currentTab: StateFlow<AppTab> = _currentTab.asStateFlow()

    // App Update & What's New State
    private val _selectedUpdateChannel = MutableStateFlow(appUpdateManager.getSelectedUpdateChannel())
    val selectedUpdateChannel: StateFlow<com.example.update.AppReleaseChannel> = _selectedUpdateChannel.asStateFlow()

    private val _updateUiState = MutableStateFlow(
        com.example.update.UpdateUiState(
            status = com.example.update.UpdateStateKind.IDLE,
            selectedChannel = appUpdateManager.getSelectedUpdateChannel(),
            installedVersionName = com.example.BuildConfig.VERSION_NAME,
            installedVersionCode = com.example.BuildConfig.VERSION_CODE,
            lastKnownValidRelease = appUpdateManager.getLastKnownValidRelease(appUpdateManager.getSelectedUpdateChannel())
        )
    )
    val updateUiState: StateFlow<com.example.update.UpdateUiState> = _updateUiState.asStateFlow()

    private val _isCheckingUpdate = MutableStateFlow(false)
    val isCheckingUpdate: StateFlow<Boolean> = _isCheckingUpdate.asStateFlow()

    private val _availableUpdate = MutableStateFlow<com.example.update.AppReleaseInfo?>(null)
    val availableUpdate: StateFlow<com.example.update.AppReleaseInfo?> = _availableUpdate.asStateFlow()

    private val _isDownloadingUpdate = MutableStateFlow(false)
    val isDownloadingUpdate: StateFlow<Boolean> = _isDownloadingUpdate.asStateFlow()

    private val _updateDownloadProgress = MutableStateFlow(0f)
    val updateDownloadProgress: StateFlow<Float> = _updateDownloadProgress.asStateFlow()

    val updatePreferences: StateFlow<com.example.update.UpdatePreferences> =
        com.example.update.UpdatePreferencesStore.preferencesFlow

    private val _updateDownloadHistory = MutableStateFlow(
        com.example.update.UpdatePreferencesStore.loadHistory(application)
    )
    val updateDownloadHistory: StateFlow<List<com.example.update.UpdateDownloadHistoryEntry>> =
        _updateDownloadHistory.asStateFlow()

    private var updateCheckJob: kotlinx.coroutines.Job? = null
    private var updateDownloadJob: kotlinx.coroutines.Job? = null
    private var updateNetworkCallback: android.net.ConnectivityManager.NetworkCallback? = null
    private var lastUpdateSectionAutoCheckMs: Long = 0L

    private val _showWhatsNewDialog = MutableStateFlow(false)
    val showWhatsNewDialog: StateFlow<Boolean> = _showWhatsNewDialog.asStateFlow()

    private val _whatsNewFeatures = MutableStateFlow<List<com.example.update.WhatsNewFeature>>(emptyList())
    val whatsNewFeatures: StateFlow<List<com.example.update.WhatsNewFeature>> = _whatsNewFeatures.asStateFlow()

    private val _releaseHistory = MutableStateFlow<List<com.example.update.StableReleaseNoteEntry>>(emptyList())
    val releaseHistory: StateFlow<List<com.example.update.StableReleaseNoteEntry>> = _releaseHistory.asStateFlow()

    private val _currentWhatsNewEntry = MutableStateFlow<com.example.update.StableReleaseNoteEntry?>(null)
    val currentWhatsNewEntry: StateFlow<com.example.update.StableReleaseNoteEntry?> = _currentWhatsNewEntry.asStateFlow()

    private val _isLoadingReleaseNotes = MutableStateFlow(false)
    val isLoadingReleaseNotes: StateFlow<Boolean> = _isLoadingReleaseNotes.asStateFlow()

    private val _releaseNotesError = MutableStateFlow<String?>(null)
    val releaseNotesError: StateFlow<String?> = _releaseNotesError.asStateFlow()

    private val _changelogSourceStatus = MutableStateFlow(com.example.update.ChangelogSourceStatus.DEFAULT)
    val changelogSourceStatus: StateFlow<com.example.update.ChangelogSourceStatus> = _changelogSourceStatus.asStateFlow()

    private val _uiMessages = MutableSharedFlow<UiMessage>()
    val uiMessages: SharedFlow<UiMessage> = _uiMessages.asSharedFlow()

    private val _toastMessage = MutableStateFlow<ToastMessage?>(null)
    val toastMessage: StateFlow<ToastMessage?> = _toastMessage.asStateFlow()

    @Volatile
    private var lastToastSignature: String? = null
    @Volatile
    private var lastToastEmittedAtMs: Long = 0L

    @Volatile
    private var lastAnnouncedGpsTier: String? = null
    @Volatile
    private var lastGpsStatusToastAtMs: Long = 0L

    fun showToast(message: String, type: ToastType = ToastType.INFO) {
        showStatusToast(title = message, subtitle = null, type = type)
    }

    fun showStatusToast(
        title: String,
        subtitle: String? = null,
        type: ToastType = ToastType.INFO
    ) {
        val cleanTitle = title.trim()
        val cleanSubtitle = subtitle?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanTitle.isEmpty()) return
        val signature = "${type.name}|$cleanTitle|${cleanSubtitle.orEmpty()}"
        val now = System.currentTimeMillis()
        if (signature == lastToastSignature && (now - lastToastEmittedAtMs) < 2_500L) {
            return
        }
        lastToastSignature = signature
        lastToastEmittedAtMs = now
        _toastMessage.value = ToastMessage(
            message = cleanTitle,
            type = type,
            subtitle = cleanSubtitle
        )
    }

    fun showSuccess(message: String) {
        showToast(message, ToastType.SUCCESS)
    }

    fun clearToast() {
        _toastMessage.value = null
    }

    // Automatic Settings Persistence & Animated Confirmation Coordinator
    val settingsAutoSaveCoordinator = com.example.settings.SettingsAutoSaveCoordinator(viewModelScope)

    // Minimalist Application Startup Loader Controller (runs ONCE per process/ViewModel lifecycle)
    val startupInitializationController = com.example.ui.loader.StartupInitializationController(viewModelScope)
    val startupLoaderState: StateFlow<com.example.ui.loader.StartupLoaderUiState> =
        startupInitializationController.uiState

    // Preserved compatibility StateFlow for HomeScreen screensaver gating
    val isPageLoading: StateFlow<Boolean> = startupLoaderState
        .map { it.isVisible }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = true
        )

    @Volatile
    private var isAppForegrounded = false

    fun retryStartupInitialization() {
        startupInitializationController.retry()
    }

    // Location State
    val locationState: StateFlow<LocationState> = locationTracker.locationState

    private val _lastValidLocation = MutableStateFlow<GeoPoint?>(null)
    val lastValidLocation: StateFlow<GeoPoint?> = _lastValidLocation.asStateFlow()

    @Volatile
    private var lastValidGpsBearing: Float? = null

    // Route State
    val activeRouteData: StateFlow<RouteData?> = routeRepository.activeRouteData
    val allRoutes: StateFlow<List<RouteEntity>> = routeRepository.allRoutes.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )
    val activeProjectRoutes: StateFlow<List<RouteEntity>> = combine(allRoutes, activeManagedProject) { routes, activeProj ->
        if (activeProj == null) {
            routes
        } else {
            val allowed = activeProj.associatedRouteIds.toSet()
            routes.filter { it.id in allowed }
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    // Project & Overlay Settings (Authoritative in-memory StateFlow synced with DataStore)
    private val _projectProfile = MutableStateFlow(preferencesManager.getInitialProjectProfile())
    val projectProfile: StateFlow<ProjectProfile> = _projectProfile.asStateFlow()

    val definedProjects: StateFlow<List<DefinedProject>> = preferencesManager.definedProjectsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = preferencesManager.getInitialDefinedProjects()
    )

    private val _overlayConfig = MutableStateFlow(preferencesManager.getInitialOverlayConfig())
    val overlayConfig: StateFlow<OverlayConfig> = _overlayConfig.asStateFlow()

    val galleryViewMode: StateFlow<String> = preferencesManager.galleryViewModeFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = preferencesManager.getInitialGalleryViewMode()
    )

    val gallerySortOption: StateFlow<String> = preferencesManager.gallerySortOptionFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = preferencesManager.getInitialGallerySortOption()
    )

    val galleryGroupOption: StateFlow<String> = preferencesManager.galleryGroupOptionFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = preferencesManager.getInitialGalleryGroupOption()
    )

    val galleryDateFilter: StateFlow<String> = preferencesManager.galleryDateFilterFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = preferencesManager.getInitialGalleryDateFilter()
    )

    fun updateGalleryPrefs(
        viewMode: String? = null,
        sortOption: String? = null,
        groupOption: String? = null,
        dateFilter: String? = null
    ) {
        val signature = listOf(
            viewMode ?: galleryViewMode.value,
            sortOption ?: gallerySortOption.value,
            groupOption ?: galleryGroupOption.value,
            dateFilter ?: galleryDateFilter.value
        ).hashCode()
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "gallery_prefs",
            sectionKey = "storage",
            valueSignature = signature
        ) {
            preferencesManager.executeSafeEdit {
                preferencesManager.updateGalleryPreferences(viewMode, sortOption, groupOption, dateFilter)
            }
        }
    }

    private val _themeMode = MutableStateFlow(preferencesManager.getInitialThemeMode())
    val themeMode: StateFlow<String> = _themeMode.asStateFlow()

    private val _recentHighwayToolIds = MutableStateFlow(
        preferencesManager.getInitialRecentHighwayToolIds()
    )
    val recentHighwayToolIds: StateFlow<List<String>> = _recentHighwayToolIds.asStateFlow()

    init {
        settingsAutoSaveCoordinator.seedPersistedSignature("theme_mode", _themeMode.value.trim().lowercase().hashCode())
        viewModelScope.launch {
            preferencesManager.themeModeFlow.collect { savedMode ->
                _themeMode.value = savedMode
            }
        }
        viewModelScope.launch {
            preferencesManager.overlayConfigFlow.collect { savedOverlay ->
                _overlayConfig.value = savedOverlay
            }
        }
        viewModelScope.launch {
            preferencesManager.recentHighwayToolIdsFlow.collect { savedRecentIds ->
                _recentHighwayToolIds.value = savedRecentIds
            }
        }
    }

    fun setThemeMode(mode: String) {
        val normalized = mode.trim().lowercase()
        _themeMode.value = normalized
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "theme_mode",
            sectionKey = "appearance",
            valueSignature = normalized.hashCode()
        ) {
            preferencesManager.executeSafeEdit {
                preferencesManager.updateThemeMode(normalized)
            }
        }
        viewModelScope.launch {
            _uiMessages.emit(UiMessage.Info("Theme updated to ${normalized.replaceFirstChar { it.uppercase() }}"))
        }
    }

    // Dynamic Location Name Detection & Resolution
    private val _currentLocationName = MutableStateFlow(
        preferencesManager.getInitialOverlayConfig().lastDetectedLocationName
    )
    val currentLocationName: StateFlow<String> = _currentLocationName.asStateFlow()

    // Single Shared Live Weather Repository (reused across Home, Weather Dashboard, Camera, Video, Settings)
    private val weatherRepository: com.example.weather.SharedWeatherRepository =
        com.example.weather.SharedWeatherRepository.instance
    private val weatherAlertNotifier = com.example.weather.WeatherAlertNotifier()
    val weatherUiState: StateFlow<com.example.model.WeatherUiState> = weatherRepository.weatherUiState
    val latestWeatherObservation: StateFlow<com.example.model.WeatherObservation?> =
        weatherRepository.latestObservation
    val weatherForecastBundle: StateFlow<com.example.model.WeatherForecastBundle?> =
        weatherRepository.forecastBundle

    val weatherIntelligenceSettings: StateFlow<com.example.model.WeatherIntelligenceSettings> =
        preferencesManager.weatherIntelligenceSettingsFlow.stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = preferencesManager.getInitialWeatherIntelligenceSettings()
        )

    val actualSiteMeasurements: StateFlow<com.example.model.ActualSiteMeasurements> =
        preferencesManager.actualSiteMeasurementsFlow.stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = preferencesManager.getInitialActualSiteMeasurements()
        )

    private val _selectedWeatherWorkActivity = MutableStateFlow(
        preferencesManager.getInitialWeatherIntelligenceSettings().primaryActivity
    )
    val selectedWeatherWorkActivity: StateFlow<com.example.model.HighwayWorkActivity> =
        _selectedWeatherWorkActivity.asStateFlow()

    val weatherExpandedSections: StateFlow<Set<String>> =
        preferencesManager.weatherExpandedSectionsFlow.stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = preferencesManager.getInitialWeatherExpandedSections()
        )

    val highwayWorkAssessments: StateFlow<List<com.example.model.ActivitySuitabilityAssessment>> =
        combine(
            latestWeatherObservation,
            weatherIntelligenceSettings,
            actualSiteMeasurements
        ) { obs, settings, site ->
            com.example.weather.IrcMorthWeatherRuleEngine.evaluateAllActivities(
                observation = obs,
                contractSpec = settings.contractSpec,
                siteMeasurements = site,
                staleThresholdMs = settings.staleDataThresholdMinutes.toLong() * 60_000L,
                bituminousConfig = settings.bituminousConfig
            )
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = com.example.weather.IrcMorthWeatherRuleEngine.evaluateAllActivities(
                observation = weatherRepository.latestObservation.value,
                contractSpec = preferencesManager.getInitialWeatherIntelligenceSettings().contractSpec,
                siteMeasurements = preferencesManager.getInitialActualSiteMeasurements(),
                bituminousConfig = preferencesManager.getInitialWeatherIntelligenceSettings().bituminousConfig
            )
        )

    val hourlyWorkSuitabilityTimeline: StateFlow<List<com.example.model.HourlyWorkWindow>> =
        combine(
            weatherForecastBundle,
            selectedWeatherWorkActivity,
            weatherIntelligenceSettings,
            actualSiteMeasurements
        ) { bundle, activity, settings, site ->
            val hours = bundle?.next24Hours().orEmpty()
            com.example.weather.IrcMorthWeatherRuleEngine.generateHourlyWorkTimeline(
                activity = activity,
                hourlyPoints = hours,
                contractSpec = settings.contractSpec,
                siteMeasurements = site,
                bituminousConfig = settings.bituminousConfig
            )
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = emptyList()
        )

    val weatherDelayRiskSummary: StateFlow<com.example.model.DelayRiskSummary> =
        combine(
            selectedWeatherWorkActivity,
            hourlyWorkSuitabilityTimeline
        ) { activity, timeline ->
            com.example.weather.WeatherDelayRiskAnalyzer.analyzeDelayRisks(
                activity = activity,
                hourlyTimeline = timeline
            )
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = com.example.weather.WeatherDelayRiskAnalyzer.analyzeDelayRisks(
                activity = preferencesManager.getInitialWeatherIntelligenceSettings().primaryActivity,
                hourlyTimeline = emptyList()
            )
        )

    val actionableWeatherAlerts: StateFlow<List<com.example.model.WeatherAlertItem>> =
        combine(
            weatherForecastBundle,
            weatherIntelligenceSettings,
            highwayWorkAssessments
        ) { bundle, settings, assessments ->
            weatherAlertNotifier.evaluateActionableAlerts(
                bundle = bundle,
                settings = settings,
                assessments = assessments
            )
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = emptyList()
        )

    fun selectWeatherWorkActivity(activity: com.example.model.HighwayWorkActivity) {
        val current = weatherIntelligenceSettings.value
        if (_selectedWeatherWorkActivity.value == activity &&
            current.primaryActivity == activity &&
            !current.bituminousConfig.usesExtendedBituminousProfile
        ) return
        _selectedWeatherWorkActivity.value = activity
        val syncedBituminous = when (activity) {
            com.example.model.HighwayWorkActivity.BC_LAYING ->
                current.bituminousConfig.withCategoryChanged(com.example.model.BituminousWorkCategory.BC)
            com.example.model.HighwayWorkActivity.DBM_LAYING ->
                current.bituminousConfig.withCategoryChanged(com.example.model.BituminousWorkCategory.DBM)
            com.example.model.HighwayWorkActivity.TACK_COAT_APPLICATION ->
                current.bituminousConfig.withOtherWorkTypeChanged(com.example.model.OtherBituminousWorkType.TACK_COAT)
            com.example.model.HighwayWorkActivity.PRIME_COAT_APPLICATION ->
                current.bituminousConfig.withOtherWorkTypeChanged(com.example.model.OtherBituminousWorkType.PRIME_COAT)
            else -> current.bituminousConfig.copy(isCustomCategoryActive = false)
        }
        val updated = current.copy(
            primaryActivity = activity,
            bituminousConfig = syncedBituminous
        )
        preferencesManager.launchSafeEdit {
            preferencesManager.updateWeatherIntelligenceSettings(updated)
        }
    }

    fun updateWeatherIntelligenceSettings(
        transform: (com.example.model.WeatherIntelligenceSettings) -> com.example.model.WeatherIntelligenceSettings
    ) {
        val updated = transform(weatherIntelligenceSettings.value)
        _selectedWeatherWorkActivity.value = updated.primaryActivity
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "weather_intelligence",
            sectionKey = "weather",
            valueSignature = updated.hashCode()
        ) {
            preferencesManager.executeSafeEdit {
                preferencesManager.updateWeatherIntelligenceSettings(updated)
            }
        }
    }

    fun resetWeatherIntelligenceSettings() {
        val defaults = com.example.model.WeatherIntelligenceSettings()
        _selectedWeatherWorkActivity.value = defaults.primaryActivity
        preferencesManager.launchSafeEdit {
            preferencesManager.updateWeatherIntelligenceSettings(defaults)
        }
        showToast("Weather & Highway Intelligence defaults restored", ToastType.SETTINGS_SAVED)
    }

    fun updateContractSpecificationConfig(spec: com.example.model.ContractSpecificationConfig) {
        updateWeatherIntelligenceSettings { it.copy(contractSpec = spec) }
    }

    fun updateActualSiteMeasurements(measurements: com.example.model.ActualSiteMeasurements) {
        preferencesManager.launchSafeEdit {
            preferencesManager.updateActualSiteMeasurements(measurements)
        }
    }

    fun toggleWeatherSection(sectionKey: String) {
        val current = weatherExpandedSections.value
        val updated = if (sectionKey in current) current - sectionKey else current + sectionKey
        preferencesManager.launchSafeEdit {
            preferencesManager.updateWeatherExpandedSections(updated)
        }
    }

    fun recordRecentHighwayToolUsage(toolId: String) {
        val cleanId = toolId.trim()
        if (cleanId.isEmpty() ||
            cleanId.lowercase(java.util.Locale.US) in PreferencesManager.EXCLUDED_RECENT_HIGHWAY_TOOL_IDS
        ) {
            return
        }
        _recentHighwayToolIds.update { current ->
            (listOf(cleanId) + current.filterNot { it == cleanId })
                .take(PreferencesManager.MAX_RECENT_HIGHWAY_TOOLS)
        }
        preferencesManager.launchSafeEdit {
            preferencesManager.recordRecentHighwayToolId(cleanId)
        }
    }

    private var manualWeatherRefreshJob: Job? = null

    fun refreshWeather(force: Boolean = true) {
        if (force && manualWeatherRefreshJob?.isActive == true) {
            return
        }
        val job = viewModelScope.launch(Dispatchers.IO) {
            val latestLivePoint = locationTracker.locationState.value.point
                ?.takeIf { !(it.latitude == 0.0 && it.longitude == 0.0) }
            val pt = latestLivePoint ?: _lastValidLocation.value
            val prevObs = weatherRepository.latestObservation.value
            val prevFetchedAtMs = prevObs?.fetchedAtMs ?: 0L
            val movedToNewLocality = pt != null && prevObs != null &&
                com.example.geo.GeoUtils.distanceMetres(
                    com.example.model.GeoPoint(prevObs.latitude, prevObs.longitude),
                    pt
                ) >= com.example.weather.SharedWeatherRepository.MIN_REFETCH_DISTANCE_M
            val locName = _currentLocationName.value.ifBlank {
                if (movedToNewLocality) "" else overlayConfig.value.lastDetectedLocationName
            }
            val ttlMs = weatherIntelligenceSettings.value.autoRefreshIntervalMinutes.toLong() * 60_000L
            val updated = weatherRepository.refreshForLocation(
                point = pt,
                resolvedLocationName = locName,
                forceRefresh = force,
                cacheTtlMs = ttlMs
            )
            val receivedFreshData = updated != null && updated.fetchedAtMs > prevFetchedAtMs
            if (receivedFreshData) {
                val bundle = weatherRepository.forecastBundle.value
                if (bundle != null && bundle.fetchedAtMs >= updated!!.fetchedAtMs) {
                    preferencesManager.saveCachedWeatherForecastBundle(bundle)
                    val alerts = weatherAlertNotifier.evaluateActionableAlerts(
                        bundle = bundle,
                        settings = weatherIntelligenceSettings.value,
                        assessments = highwayWorkAssessments.value
                    )
                    weatherAlertNotifier.dispatchSystemNotifications(getApplication(), alerts)
                    if (isAppForegrounded && !homeGlobalRefreshInFlight.get()) {
                        val tempAlert = alerts.firstOrNull {
                            it.category.contains("TEMP", ignoreCase = true) &&
                                it.severity != com.example.model.WeatherAlertSeverity.ADVISORY
                        }
                        if (tempAlert != null) {
                            showStatusToast(
                                title = "Temperature alert",
                                subtitle = tempAlert.title,
                                type = ToastType.WARNING
                            )
                        } else if (updated != null) {
                            showStatusToast(
                                title = "Weather updated",
                                subtitle = "${updated.roundedTempC}°C • ${updated.conditionLabel}",
                                type = ToastType.INFO
                            )
                        }
                    }
                } else if (updated != null) {
                    preferencesManager.saveCachedWeatherObservation(updated)
                    if (isAppForegrounded && !homeGlobalRefreshInFlight.get()) {
                        showStatusToast(
                            title = "Weather updated",
                            subtitle = "${updated.roundedTempC}°C • ${updated.conditionLabel}",
                            type = ToastType.INFO
                        )
                    }
                }
            }
        }
        if (force) {
            manualWeatherRefreshJob = job
        }
    }

    fun refreshLocationName() {
        viewModelScope.launch {
            val pt = locationTracker.locationState.value.point
            if (pt != null) {
                com.example.location.LocationNameResolver.invalidateCache()
                val name = com.example.location.LocationNameResolver.resolveLocationName(
                    context = getApplication(),
                    latitude = pt.latitude,
                    longitude = pt.longitude
                )
                if (name.isNotBlank()) {
                    _currentLocationName.value = name
                    preferencesManager.updateLastDetectedLocationName(name)
                    weatherRepository.attachResolvedLocationName(name)
                    showToast("Location updated: $name", ToastType.SUCCESS)
                } else {
                    showToast("Unable to resolve area name. Check network.", ToastType.WARNING)
                }
            } else {
                showToast("Acquiring GPS fix for location...", ToastType.INFO)
            }
        }
    }

    val mapThemePreference: StateFlow<String> = preferencesManager.mapThemeFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = preferencesManager.getInitialMapTheme()
    )

    fun setMapTheme(theme: String) {
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "map_theme",
            sectionKey = "offline_maps",
            valueSignature = theme.lowercase().hashCode()
        ) {
            preferencesManager.executeSafeEdit {
                preferencesManager.updateMapTheme(theme)
            }
        }
        viewModelScope.launch {
            val label = when (theme.lowercase()) {
                "light" -> "Light"
                "dark" -> "Dark"
                else -> "System Default"
            }
            _uiMessages.emit(UiMessage.Info("Map Theme: $label"))
        }
    }

    val mapTypePreference: StateFlow<String> = preferencesManager.mapTypeFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = preferencesManager.getInitialMapType()
    )

    /**
     * Effective mini-map background layer ("standard" Normal OSM or "satellite" Satellite imagery),
     * preserving the selected mode per active project while defaulting to the global mapTypePreference.
     */
    val effectiveMiniMapLayer: StateFlow<String> = combine(
        mapTypePreference,
        centralizedProjectRepository.activeProject
    ) { globalType, activeProj ->
        val projLayer = activeProj?.gpsDirectionConfig?.preferredMapLayer?.trim()?.lowercase().orEmpty()
        when (projLayer) {
            "satellite", "standard" -> projLayer
            else -> if (globalType.equals("satellite", ignoreCase = true)) "satellite" else "standard"
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = if (preferencesManager.getInitialMapType().equals("satellite", ignoreCase = true)) "satellite" else "standard"
    )

    fun setMapType(type: String) {
        val normalized = if (type.equals("satellite", ignoreCase = true)) "satellite" else "standard"
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "map_type",
            sectionKey = "offline_maps",
            valueSignature = normalized.hashCode()
        ) {
            preferencesManager.executeSafeEdit {
                preferencesManager.updateMapType(normalized)
            }
        }
        viewModelScope.launch {
            val label = if (normalized == "satellite") "Satellite" else "Standard (Street)"
            _uiMessages.emit(UiMessage.Info("Map Type: $label"))
        }
    }

    /**
     * Switches the mini map visual layer (Normal OSM <-> Satellite) and preserves the choice
     * for the active project. Strictly visual — never modifies GPS, chainage, calibration, or route matching.
     */
    fun setMiniMapLayerForActiveProject(type: String) {
        val normalized = if (type.equals("satellite", ignoreCase = true)) "satellite" else "standard"
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "map_type",
            sectionKey = "offline_maps",
            valueSignature = normalized.hashCode()
        ) {
            preferencesManager.executeSafeEdit {
                preferencesManager.updateMapType(normalized)
            }
        }
        val activeProj = centralizedProjectRepository.activeProject.value
        if (activeProj != null && activeProj.gpsDirectionConfig.preferredMapLayer != normalized) {
            viewModelScope.launch {
                val updated = activeProj.copy(
                    gpsDirectionConfig = activeProj.gpsDirectionConfig.copy(
                        preferredMapLayer = normalized
                    )
                )
                centralizedProjectRepository.updateProject(updated)
            }
        }
    }

    /**
     * Toggles visual mini-map orientation between Direction-Up and North-Up without
     * affecting GPS tracking, chainage, calibration, or LHS/RHS route selection.
     */
    fun toggleMiniMapOrientationMode() {
        updateHomeScreensaverState { current ->
            val next = if (current.miniMapOrientation == com.example.model.MiniMapOrientationMode.NORTH_UP) {
                com.example.model.MiniMapOrientationMode.DIRECTION_UP
            } else {
                com.example.model.MiniMapOrientationMode.NORTH_UP
            }
            current.withOrientation(next)
        }
    }

    val offlineMapSyncManager: com.example.geo.OfflineMapSyncManager =
        com.example.geo.OfflineMapSyncManager.shared
    val offlineMapSyncState: StateFlow<com.example.geo.OfflineMapSyncState> =
        offlineMapSyncManager.syncState

    val offlineMapAutoPreload: StateFlow<Boolean> = preferencesManager.offlineMapAutoPreloadFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = preferencesManager.getInitialOfflineMapAutoPreload()
    )

    val offlineMapWifiOnly: StateFlow<Boolean> = preferencesManager.offlineMapWifiOnlyFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = preferencesManager.getInitialOfflineMapWifiOnly()
    )

    fun setOfflineMapAutoPreload(enabled: Boolean) {
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "offline_auto_preload",
            sectionKey = "offline_maps",
            valueSignature = enabled.hashCode()
        ) {
            preferencesManager.executeSafeEdit {
                preferencesManager.updateOfflineMapPreferences(autoPreload = enabled)
            }
        }
        offlineMapSyncManager.updatePreferences(
            context = getApplication(),
            autoPreload = enabled,
            wifiOnly = offlineMapWifiOnly.value
        )
    }

    fun setOfflineMapWifiOnly(enabled: Boolean) {
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "offline_wifi_only",
            sectionKey = "offline_maps",
            valueSignature = enabled.hashCode()
        ) {
            preferencesManager.executeSafeEdit {
                preferencesManager.updateOfflineMapPreferences(wifiOnly = enabled)
            }
        }
        offlineMapSyncManager.updatePreferences(
            context = getApplication(),
            autoPreload = offlineMapAutoPreload.value,
            wifiOnly = enabled
        )
    }

    fun pauseOfflineMapSync() {
        offlineMapSyncManager.pauseSync(getApplication())
    }

    fun resumeOfflineMapSync() {
        offlineMapSyncManager.resumeSync(getApplication())
    }

    fun retryOfflineMapSync() {
        offlineMapSyncManager.retrySync(getApplication())
    }

    fun clearInactiveOfflineMapCache() {
        viewModelScope.launch(Dispatchers.IO) {
            offlineMapSyncManager.clearInactiveProjectCaches(
                context = getApplication(),
                activeRouteId = activeRouteData.value?.id
            )
            showToast("Cleared inactive project offline map cache", ToastType.SUCCESS)
        }
    }

    val preferredExternalNavAppId: StateFlow<String?> = preferencesManager.preferredExternalNavAppIdFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = preferencesManager.getInitialPreferredExternalNavAppId()
    )

    fun setPreferredExternalNavAppId(appId: String?) {
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "preferred_external_nav",
            sectionKey = "chainage",
            valueSignature = (appId ?: "").hashCode()
        ) {
            preferencesManager.executeSafeEdit {
                preferencesManager.updatePreferredExternalNavAppId(appId)
            }
        }
    }

    // Persistent Navigate to Chainage live navigation state (reuses existing single GPS stream; survives rotation & tab switches)
    private val chainageLiveNavigationTracker = com.example.navigation.ChainageLiveNavigationTracker()
    private val _activeChainageNavTarget = MutableStateFlow<com.example.navigation.ActiveChainageNavigationTarget?>(null)
    val activeChainageNavTarget: StateFlow<com.example.navigation.ActiveChainageNavigationTarget?> =
        _activeChainageNavTarget.asStateFlow()

    private val _liveChainageNavState = MutableStateFlow<com.example.navigation.ChainageLiveNavigationState?>(null)
    val liveChainageNavState: StateFlow<com.example.navigation.ChainageLiveNavigationState?> =
        _liveChainageNavState.asStateFlow()

    fun startChainageNavigationTarget(target: com.example.navigation.ActiveChainageNavigationTarget) {
        _activeChainageNavTarget.value = target
        val initial = chainageLiveNavigationTracker.startNavigation(target)
        _liveChainageNavState.value = initial
        // Immediately evaluate against latest known live fix so status/remaining updates without waiting
        val loc = locationTracker.locationState.value
        val updated = chainageLiveNavigationTracker.update(
            matchResult = liveMatchResult.value,
            gpsPoint = loc.point,
            gpsAccuracy = loc.accuracy,
            routeData = activeRouteData.value,
            calibration = activeKmzCalibration.value
        )
        if (updated != null) {
            _liveChainageNavState.value = updated
            if (chainageLiveNavigationTracker.consumeArrivalNotification()) {
                com.example.navigation.ChainageArrivalNotifier.notifyDestinationReached(getApplication(), target)
            }
        }
    }

    fun clearChainageNavigationTarget() {
        chainageLiveNavigationTracker.clear()
        _activeChainageNavTarget.value = null
        _liveChainageNavState.value = null
    }

    val surveyShow200mLabels: StateFlow<Boolean> = preferencesManager.surveyShow200mLabelsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = preferencesManager.getInitialSurveyShow200mLabels()
    )

    val surveyShowCentreline: StateFlow<Boolean> = preferencesManager.surveyShowCentrelineFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = preferencesManager.getInitialSurveyShowCentreline()
    )

    val surveyShowGpsTrack: StateFlow<Boolean> = preferencesManager.surveyShowGpsTrackFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = preferencesManager.getInitialSurveyShowGpsTrack()
    )

    val surveyShowLaneTrack: StateFlow<Boolean> = preferencesManager.surveyShowLaneTrackFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = preferencesManager.getInitialSurveyShowLaneTrack()
    )

    val surveyShowMarkers: StateFlow<Boolean> = preferencesManager.surveyShowMarkersFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = preferencesManager.getInitialSurveyShowMarkers()
    )

    val surveyMapType: StateFlow<String> = preferencesManager.surveyMapTypeFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = preferencesManager.getInitialSurveyMapType()
    )

    fun updateSurveyMapPreferences(
        show200mLabels: Boolean? = null,
        showCentreline: Boolean? = null,
        showGpsTrack: Boolean? = null,
        showLaneTrack: Boolean? = null,
        showMarkers: Boolean? = null,
        mapType: String? = null
    ) {
        val signature = listOf(
            show200mLabels ?: surveyShow200mLabels.value,
            showCentreline ?: surveyShowCentreline.value,
            showGpsTrack ?: surveyShowGpsTrack.value,
            showLaneTrack ?: surveyShowLaneTrack.value,
            showMarkers ?: surveyShowMarkers.value,
            mapType ?: surveyMapType.value
        ).hashCode()
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "survey_map_prefs",
            sectionKey = "offline_maps",
            valueSignature = signature
        ) {
            preferencesManager.executeSafeEdit {
                preferencesManager.updateSurveyMapPreferences(
                    show200mLabels = show200mLabels,
                    showCentreline = showCentreline,
                    showGpsTrack = showGpsTrack,
                    showLaneTrack = showLaneTrack,
                    showMarkers = showMarkers,
                    mapType = mapType
                )
            }
        }
    }

    private val _homeScreensaverSettings = MutableStateFlow(preferencesManager.getInitialHomeScreensaverSettings())
    val homeScreensaverSettings: StateFlow<HomeScreensaverSettings> = _homeScreensaverSettings.asStateFlow()
    private val _isScreensaverActive = MutableStateFlow(false)
    val isScreensaverActive: StateFlow<Boolean> = _isScreensaverActive.asStateFlow()
    private val _isScreensaverScreenOff = MutableStateFlow(false)
    val isScreensaverScreenOff: StateFlow<Boolean> = _isScreensaverScreenOff.asStateFlow()
    private val _isScreensaverAodActive = MutableStateFlow(false)
    val isScreensaverAodActive: StateFlow<Boolean> = _isScreensaverAodActive.asStateFlow()
    private val _screensaverSensorPosture = MutableStateFlow<com.example.ui.home.ScreensaverSensorPosture?>(null)
    val screensaverSensorPosture: StateFlow<com.example.ui.home.ScreensaverSensorPosture?> = _screensaverSensorPosture.asStateFlow()
    val isKmStoneServiceRunning: StateFlow<Boolean> = CtecsNavigationTelemetryHub.isKmStoneServiceRunning
    val kmStoneServiceStatusNote: StateFlow<String?> = CtecsNavigationTelemetryHub.kmStoneServiceStatusNote
    val lastKmStoneHubEvent: StateFlow<com.example.navigation.KmStoneAlertEvent?> = CtecsNavigationTelemetryHub.lastKmStoneEvent
    private val homeScreensaverMutationLock = Any()
    private var homeScreensaverWriteVersion = 0L
    private var homeScreensaverFlushedVersion = 0L
    private var homeScreensaverWriteJob: Job? = null

    private val _navigationNotificationSettings =
        MutableStateFlow(preferencesManager.getInitialNavigationNotificationSettings())
    val navigationNotificationSettings: StateFlow<com.example.model.NavigationNotificationSettings> =
        _navigationNotificationSettings.asStateFlow()
    private val navNotifMutationLock = Any()
    private var navNotifWriteVersion = 0L
    private var navNotifFlushedVersion = 0L
    private var navNotifWriteJob: Job? = null

    private val _widgetSettings = MutableStateFlow(preferencesManager.getInitialWidgetSettings())
    val widgetSettings: StateFlow<com.example.model.CtecsWidgetSettings> = _widgetSettings.asStateFlow()
    private val widgetSettingsMutationLock = Any()
    private var widgetSettingsWriteVersion = 0L
    private var widgetSettingsFlushedVersion = 0L
    private var widgetSettingsWriteJob: Job? = null

    private val _kmStoneAlertSettings = MutableStateFlow(preferencesManager.getInitialKmStoneAlertSettings())
    val kmStoneAlertSettings: StateFlow<com.example.model.KmStoneAlertSettings> = _kmStoneAlertSettings.asStateFlow()
    private val kmStoneAlertMutationLock = Any()
    private var kmStoneAlertWriteVersion = 0L
    private var kmStoneAlertFlushedVersion = 0L
    private var kmStoneAlertWriteJob: Job? = null

    private val _lastKmStoneAlertEvent = MutableStateFlow<com.example.navigation.KmStoneAlertEvent?>(null)
    val lastKmStoneAlertEvent: StateFlow<com.example.navigation.KmStoneAlertEvent?> = _lastKmStoneAlertEvent.asStateFlow()

    private val _chainageAlarmSettings = MutableStateFlow(preferencesManager.getInitialChainageAlarmSettings())
    val chainageAlarmSettings: StateFlow<com.example.model.ChainageAlarmSettings> = _chainageAlarmSettings.asStateFlow()
    private val chainageAlarmMutationLock = Any()
    private var chainageAlarmWriteVersion = 0L
    private var chainageAlarmFlushedVersion = 0L

    private val _lastChainageAlarmEvent = MutableStateFlow<com.example.navigation.ChainageAlarmTriggerEvent?>(null)
    val lastChainageAlarmEvent: StateFlow<com.example.navigation.ChainageAlarmTriggerEvent?> = _lastChainageAlarmEvent.asStateFlow()

    private val _globalVoiceSettings = MutableStateFlow(preferencesManager.getInitialGlobalVoiceSettings())
    val globalVoiceSettings: StateFlow<com.example.model.GlobalVoiceSettings> = _globalVoiceSettings.asStateFlow()

    val voiceEngineState: StateFlow<com.example.model.VoiceEngineState> =
        com.example.voice.CtecsVoiceManager.engineState

    fun updateGlobalVoiceSettings(
        transform: (com.example.model.GlobalVoiceSettings) -> com.example.model.GlobalVoiceSettings
    ) {
        val updated = transform(_globalVoiceSettings.value).normalized()
        _globalVoiceSettings.value = updated
        CtecsNavigationTelemetryHub.updateTelemetry(globalVoiceSettings = updated)
        com.example.voice.CtecsVoiceManager.applySettings(updated)
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { preferencesManager.updateGlobalVoiceSettings(updated) }
                .onFailure { android.util.Log.e("MainViewModel", "Failed persisting global voice settings", it) }
        }
        // Keep Chainage Alarm voice toggle aligned with the single global voice setting
        if (_chainageAlarmSettings.value.voiceEnabled != updated.enabled) {
            updateChainageAlarmState { current ->
                current.withGlobalSettings(
                    alertIntervalMetres = current.alertIntervalMetres,
                    voiceEnabled = updated.enabled,
                    soundSource = current.soundSource,
                    soundUri = current.soundUri,
                    soundTitle = current.soundTitle,
                    volumePercent = current.volumePercent,
                    vibrateEnabled = current.vibrateEnabled
                )
            }
        }
    }

    fun resetGlobalVoiceSettings() {
        val defaults = com.example.model.GlobalVoiceSettings.defaultSettings()
        updateGlobalVoiceSettings { defaults }
        showToast("Voice settings reset to default", ToastType.SETTINGS_SAVED)
    }

    fun previewGlobalVoice(
        sampleText: String? = null,
        settingsOverride: com.example.model.GlobalVoiceSettings? = null
    ) {
        val target = _chainageAlarmSettings.value.alarms.firstOrNull()?.formattedTargetChainage
        val currentCh = liveMatchResult.value.chainage?.format()
        val message = sampleText?.takeIf { it.isNotBlank() }
            ?: com.example.model.VoiceAnnouncementFormatter.formatPreviewSample(
                currentChainage = currentCh,
                targetChainage = target
            )
        val result = com.example.voice.CtecsVoiceManager.preview(
            context = getApplication(),
            sampleText = message,
            settingsOverride = settingsOverride ?: _globalVoiceSettings.value
        )
        if (result != com.example.model.VoiceEnqueueResult.ACCEPTED) {
            showToast(
                com.example.voice.CtecsVoiceManager.engineState.value.lastError
                    ?: "Voice preview could not be played. Check TTS engine.",
                ToastType.ERROR
            )
        }
    }

    fun retryVoiceEngine() {
        com.example.voice.CtecsVoiceManager.retryEngine(getApplication())
        showToast("Reinitializing voice engine...", ToastType.INFO)
    }

    fun runVoiceDiagnosticTest() {
        val result = com.example.voice.CtecsVoiceManager.runVoiceTest(getApplication())
        if (result != com.example.model.VoiceEnqueueResult.ACCEPTED) {
            showToast(
                com.example.voice.CtecsVoiceManager.engineState.value.lastError
                    ?: "Voice test could not start. Check TTS engine.",
                ToastType.ERROR
            )
        }
    }

    fun refreshVoiceEnvironment() {
        com.example.voice.CtecsVoiceManager.refreshVoiceEnvironment(getApplication())
        showToast("Refreshing TTS engines and voice data...", ToastType.INFO)
    }

    fun acceptSuggestedVoiceEngine(enginePackage: String) {
        val updated = com.example.voice.CtecsVoiceManager.confirmFallbackEngine(
            context = getApplication(),
            enginePackage = enginePackage
        )
        _globalVoiceSettings.value = updated
        CtecsNavigationTelemetryHub.updateTelemetry(globalVoiceSettings = updated)
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { preferencesManager.updateGlobalVoiceSettings(updated) }
                .onFailure { android.util.Log.e("MainViewModel", "Failed persisting selected TTS engine", it) }
        }
        val label = com.example.voice.CtecsVoiceManager.engineState.value.installedEngines
            .firstOrNull { it.packageName.equals(enginePackage, ignoreCase = true) }?.label
            ?: enginePackage
        showToast("Switched speech engine to $label", ToastType.SETTINGS_SAVED)
    }

    private fun updateWidgetSettingsState(
        transform: (com.example.model.CtecsWidgetSettings) -> com.example.model.CtecsWidgetSettings
    ) {
        val (myVersion, snapshot) = synchronized(widgetSettingsMutationLock) {
            widgetSettingsWriteVersion += 1L
            val updated = transform(_widgetSettings.value)
            _widgetSettings.value = updated
            widgetSettingsWriteVersion to updated
        }
        CtecsNavigationTelemetryHub.updateTelemetry(widgetSettings = snapshot)
        com.example.widget.CtecsWidgetUpdater.cacheWidgetSettings(getApplication(), snapshot)
        com.example.widget.CtecsWidgetUpdater.updateAllWidgets(getApplication())
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "widget_settings",
            sectionKey = "widgets",
            valueSignature = snapshot.hashCode()
        ) {
            preferencesManager.executeSafeEdit {
                val (targetVersion, targetSnapshot) = synchronized(widgetSettingsMutationLock) {
                    if (widgetSettingsWriteVersion <= widgetSettingsFlushedVersion) return@executeSafeEdit
                    widgetSettingsWriteVersion to _widgetSettings.value
                }
                preferencesManager.updateWidgetSettings(targetSnapshot)
                synchronized(widgetSettingsMutationLock) {
                    if (targetVersion > widgetSettingsFlushedVersion) {
                        widgetSettingsFlushedVersion = targetVersion
                    }
                }
            }
        }
    }

    fun updateWidgetSettings(
        transform: (com.example.model.CtecsWidgetSettings) -> com.example.model.CtecsWidgetSettings
    ) {
        updateWidgetSettingsState(transform)
    }

    fun updateWidgetInstanceConfig(config: com.example.model.CtecsWidgetInstanceConfig) {
        updateWidgetSettingsState { current ->
            current.withInstanceConfig(config)
        }
    }

    fun removeWidgetInstanceOverride(appWidgetId: Int) {
        updateWidgetSettingsState { current ->
            current.withoutInstanceConfig(appWidgetId)
        }
    }

    fun resetWidgetSettings() {
        val defaults = com.example.model.CtecsWidgetSettings.defaultSettings()
        updateWidgetSettingsState { defaults }
        showToast("Widget settings reset to default", ToastType.SUCCESS)
    }

    fun refreshHomeScreenWidgetsNow() {
        refreshLocation()
        com.example.widget.CtecsWidgetUpdater.updateAllWidgets(getApplication())
        showToast("Home-screen widgets refreshed", ToastType.SUCCESS)
    }

    private fun updateKmStoneAlertState(
        transform: (com.example.model.KmStoneAlertSettings) -> com.example.model.KmStoneAlertSettings
    ) {
        val (myVersion, snapshot) = synchronized(kmStoneAlertMutationLock) {
            kmStoneAlertWriteVersion += 1L
            val updated = transform(_kmStoneAlertSettings.value)
            _kmStoneAlertSettings.value = updated
            kmStoneAlertWriteVersion to updated
        }
        CtecsNavigationTelemetryHub.updateTelemetry(kmStoneAlertSettings = snapshot)
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "km_stone_alerts",
            sectionKey = "km_stone_alerts",
            valueSignature = snapshot.hashCode()
        ) {
            preferencesManager.executeSafeEdit {
                val (targetVersion, targetSnapshot) = synchronized(kmStoneAlertMutationLock) {
                    if (kmStoneAlertWriteVersion <= kmStoneAlertFlushedVersion) return@executeSafeEdit
                    kmStoneAlertWriteVersion to _kmStoneAlertSettings.value
                }
                preferencesManager.updateKmStoneAlertSettings(targetSnapshot)
                synchronized(kmStoneAlertMutationLock) {
                    if (targetVersion > kmStoneAlertFlushedVersion) {
                        kmStoneAlertFlushedVersion = targetVersion
                    }
                }
            }
        }
    }

    fun updateKmStoneAlertSettings(
        transform: (com.example.model.KmStoneAlertSettings) -> com.example.model.KmStoneAlertSettings
    ) {
        updateKmStoneAlertState(transform)
        val updated = _kmStoneAlertSettings.value
        if (updated.enabled && updated.lockScreenNotificationsEnabled && activeRouteData.value != null) {
            startLocation()
        }
        syncBackgroundNavigationService()
    }

    fun resetKmStoneAlertSettings() {
        val defaults = com.example.model.KmStoneAlertSettings.defaultSettings()
        updateKmStoneAlertState { defaults }
        CtecsNavigationTelemetryHub.sharedKmStoneDetector.reset()
        syncBackgroundNavigationService()
        showToast("KM Stone Arrival alert settings reset to default", ToastType.SUCCESS)
    }

    private fun updateChainageAlarmState(
        transform: (com.example.model.ChainageAlarmSettings) -> com.example.model.ChainageAlarmSettings
    ): com.example.model.ChainageAlarmSettings {
        val snapshot = synchronized(chainageAlarmMutationLock) {
            chainageAlarmWriteVersion += 1L
            val updated = transform(_chainageAlarmSettings.value)
            _chainageAlarmSettings.value = updated
            updated
        }
        CtecsNavigationTelemetryHub.updateTelemetry(chainageAlarmSettings = snapshot)
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "chainage_alarms",
            sectionKey = "chainage_alarms",
            valueSignature = snapshot.hashCode()
        ) {
            preferencesManager.executeSafeEdit {
                val (targetVersion, targetSnapshot) = synchronized(chainageAlarmMutationLock) {
                    if (chainageAlarmWriteVersion <= chainageAlarmFlushedVersion) return@executeSafeEdit
                    chainageAlarmWriteVersion to _chainageAlarmSettings.value
                }
                preferencesManager.updateChainageAlarmSettings(targetSnapshot)
                synchronized(chainageAlarmMutationLock) {
                    if (targetVersion > chainageAlarmFlushedVersion) {
                        chainageAlarmFlushedVersion = targetVersion
                    }
                }
            }
        }
        return snapshot
    }

    fun updateChainageAlarmSettings(
        transform: (com.example.model.ChainageAlarmSettings) -> com.example.model.ChainageAlarmSettings
    ) {
        try {
            val updated = updateChainageAlarmState(transform)
            if (updated.hasActiveEnabledAlarms && activeRouteData.value != null &&
                com.example.navigation.KmStoneMonitoringForegroundService.hasLocationPermission(getApplication())
            ) {
                isAppForegrounded = true
                runCatching { locationTracker.startTracking() }
                    .onFailure { android.util.Log.e("MainViewModel", "Failed starting GPS tracker for Chainage Alarm", it) }
            }
            syncBackgroundNavigationService()
        } catch (t: Throwable) {
            android.util.Log.e("MainViewModel", "Failed updating Chainage Alarm settings", t)
            showToast("Unable to update alarm settings. Please try again.", ToastType.ERROR)
        }
    }

    fun saveChainageAlarm(alarm: com.example.model.ChainageAlarmItem) {
        saveChainageAlarmDraft(alarm = alarm)
    }

    /**
     * Atomically validates and saves a Chainage Alarm (and optional alert/sound/background preferences)
     * in a single state transition with a single monitoring service sync.
     * Returns null on success, or a user-facing error message on failure without crashing.
     */
    fun saveChainageAlarmDraft(
        alarm: com.example.model.ChainageAlarmItem,
        alertMode: com.example.model.ChainageAlarmAlertMode? = null,
        soundSource: com.example.model.ChainageAlarmSoundSource? = null,
        soundUri: String? = null,
        soundTitle: String? = null,
        volumePercent: Int? = null,
        vibrateEnabled: Boolean? = null,
        defaultAnnouncementDistanceMetres: Int? = null,
        backgroundMonitoringEnabled: Boolean? = null,
        isNewAlarm: Boolean = false
    ): String? {
        return try {
            val maxChainage = com.example.model.ChainageAlarmItem.MAX_CHAINAGE_METRES
            if (alarm.targetChainageMetres < 0L || alarm.targetChainageMetres > maxChainage) {
                return "Invalid chainage value (0 to 100000+000)"
            }
            val safeStages = alarm.stageDistancesMetres
                .map { it.coerceIn(0, 10_000) }
                .distinct()
                .sortedDescending()
                .ifEmpty { listOf(500, 0) }
            val existingIds = _chainageAlarmSettings.value.alarms.mapTo(HashSet()) { it.id }
            val safeId = when {
                alarm.id.isBlank() -> java.util.UUID.randomUUID().toString()
                isNewAlarm && alarm.id in existingIds -> java.util.UUID.randomUUID().toString()
                else -> alarm.id
            }
            val sanitizedAlarm = alarm.copy(
                id = safeId,
                label = alarm.label.trim(),
                stageDistancesMetres = safeStages,
                rearmDistanceMetres = alarm.rearmDistanceMetres.coerceIn(50, 2000)
            )
            CtecsNavigationTelemetryHub.sharedChainageAlarmEngine.resetAlarm(sanitizedAlarm.id)
            val normalized = if (sanitizedAlarm.enabled) {
                sanitizedAlarm.markReactivated()
            } else {
                com.example.navigation.ChainageAlarmFeedbackManager.cancelAlarmNotification(
                    getApplication(),
                    sanitizedAlarm.id
                )
                sanitizedAlarm.markDisabled()
            }
            val appCtx = getApplication<Application>()
            val hasLocPerm = com.example.navigation.KmStoneMonitoringForegroundService.hasLocationPermission(appCtx)

            updateChainageAlarmSettings { current ->
                val withAlarm = current.withAddedOrUpdatedAlarm(normalized)
                val requestedBg = backgroundMonitoringEnabled ?: withAlarm.backgroundMonitoringEnabled
                withAlarm.copy(
                    masterEnabled = if (normalized.enabled) true else current.masterEnabled,
                    alertMode = alertMode ?: current.alertMode,
                    soundSource = soundSource ?: current.soundSource,
                    soundUri = soundUri ?: current.soundUri,
                    soundTitle = soundTitle ?: current.soundTitle,
                    volumePercent = (volumePercent ?: current.volumePercent).coerceIn(0, 100),
                    vibrateEnabled = vibrateEnabled ?: current.vibrateEnabled,
                    defaultAnnouncementDistanceMetres = (defaultAnnouncementDistanceMetres
                        ?: current.defaultAnnouncementDistanceMetres).coerceIn(50, 10_000),
                    backgroundMonitoringEnabled = requestedBg && withAlarm.alarms.any { it.isEligibleForMonitoring() } &&
                        (hasLocPerm || backgroundMonitoringEnabled == true)
                )
            }
            null
        } catch (t: Throwable) {
            android.util.Log.e("MainViewModel", "Failed saving Chainage Alarm draft", t)
            "Could not save alarm. Please verify values and retry."
        }
    }

    /**
     * Minimalist save for the compact Add/Edit Chainage Alarm popup.
     * Configures only target chainage and background monitoring preference while preserving
     * existing alarm metadata/ID when editing and inheriting global settings centrally.
     */
    fun saveSimpleChainageAlarm(
        alarmId: String?,
        targetChainageMetres: Long,
        backgroundMonitoringEnabled: Boolean
    ): String? {
        return try {
            val maxChainage = com.example.model.ChainageAlarmItem.MAX_CHAINAGE_METRES
            if (targetChainageMetres < 0L || targetChainageMetres > maxChainage) {
                return "Enter a valid chainage (e.g. 168+400)"
            }
            val currentAlarms = _chainageAlarmSettings.value.alarms
            val existing = alarmId?.let { id -> currentAlarms.firstOrNull { it.id == id } }
            val resolvedId = existing?.id ?: java.util.UUID.randomUUID().toString()
            val targetChanged = existing == null || existing.targetChainageMetres != targetChainageMetres
            val updatedItem = if (existing != null) {
                val base = existing.copy(
                    targetChainageMetres = targetChainageMetres,
                    backgroundMonitoringEnabled = backgroundMonitoringEnabled
                )
                if (targetChanged) base.markReactivated() else base
            } else {
                com.example.model.ChainageAlarmItem(
                    id = resolvedId,
                    targetChainageMetres = targetChainageMetres,
                    sideFilter = com.example.model.ChainageAlarmSideFilter.ANY,
                    directionFilter = com.example.model.ChainageAlarmDirectionFilter.ANY,
                    enabled = true,
                    backgroundMonitoringEnabled = backgroundMonitoringEnabled
                )
            }
            if (targetChanged) {
                CtecsNavigationTelemetryHub.sharedChainageAlarmEngine.resetAlarm(resolvedId)
            }
            val hasLocPerm = com.example.navigation.KmStoneMonitoringForegroundService.hasLocationPermission(getApplication())
            updateChainageAlarmSettings { current ->
                val withAlarm = current.withAddedOrUpdatedAlarm(updatedItem)
                withAlarm.copy(
                    masterEnabled = true,
                    backgroundMonitoringEnabled = hasLocPerm && withAlarm.hasAnyBackgroundEnabledAlarm
                )
            }
            null
        } catch (t: Throwable) {
            android.util.Log.e("MainViewModel", "Failed saving simple Chainage Alarm", t)
            "Could not save alarm. Please try again."
        }
    }

    /**
     * Persists centralized Global Alarm Settings applied dynamically to all active alarms
     * without resetting any alarm's independent milestone progress.
     */
    fun saveGlobalChainageAlarmSettings(
        alertIntervalMetres: Int,
        voiceEnabled: Boolean,
        soundSource: com.example.model.ChainageAlarmSoundSource,
        soundUri: String,
        soundTitle: String,
        volumePercent: Int,
        vibrateEnabled: Boolean
    ): String? {
        return try {
            val minM = com.example.model.ChainageAlarmSettings.MIN_ALERT_INTERVAL_METRES
            val maxM = com.example.model.ChainageAlarmSettings.MAX_ALERT_INTERVAL_METRES
            if (alertIntervalMetres !in minM..maxM) {
                return "Alert interval must be between ${minM} m and ${maxM} m"
            }
            updateChainageAlarmSettings { current ->
                current.withGlobalSettings(
                    alertIntervalMetres = alertIntervalMetres,
                    voiceEnabled = voiceEnabled,
                    soundSource = soundSource,
                    soundUri = soundUri,
                    soundTitle = soundTitle,
                    volumePercent = volumePercent,
                    vibrateEnabled = vibrateEnabled
                )
            }
            if (_globalVoiceSettings.value.enabled != voiceEnabled) {
                updateGlobalVoiceSettings { it.copy(enabled = voiceEnabled) }
            }
            null
        } catch (t: Throwable) {
            android.util.Log.e("MainViewModel", "Failed saving global Chainage Alarm settings", t)
            "Could not save global alarm settings. Please try again."
        }
    }

    fun toggleChainageAlarmEnabled(alarmId: String, enabled: Boolean) {
        if (enabled) {
            CtecsNavigationTelemetryHub.sharedChainageAlarmEngine.resetAlarm(alarmId)
            updateChainageAlarmSettings { current ->
                current.withReactivatedAlarm(alarmId)
            }
        } else {
            com.example.navigation.ChainageAlarmFeedbackManager.cancelAlarmNotification(
                getApplication(),
                alarmId
            )
            if (_lastChainageAlarmEvent.value?.alarm?.id == alarmId) {
                com.example.navigation.ChainageAlarmFeedbackManager.stopActiveAlertPlayback()
                _lastChainageAlarmEvent.value = null
            }
            updateChainageAlarmSettings { current ->
                current.withDisabledAlarm(alarmId)
            }
        }
    }

    fun dismissChainageAlarm(alarmId: String) {
        com.example.navigation.ChainageAlarmFeedbackManager.stopActiveAlertPlayback()
        com.example.navigation.ChainageAlarmFeedbackManager.cancelAlarmNotification(
            getApplication(),
            alarmId
        )
        CtecsNavigationTelemetryHub.sharedChainageAlarmEngine.resetAlarm(alarmId)
        if (_lastChainageAlarmEvent.value?.alarm?.id == alarmId) {
            _lastChainageAlarmEvent.value = null
            CtecsNavigationTelemetryHub.recordChainageAlarmEvent(null)
        }
        updateChainageAlarmSettings { current ->
            current.withDismissedAlarm(alarmId)
        }
    }

    fun snoozeChainageAlarm(alarmId: String) {
        com.example.navigation.ChainageAlarmFeedbackManager.stopActiveAlertPlayback()
        com.example.navigation.ChainageAlarmFeedbackManager.cancelAlarmNotification(
            getApplication(),
            alarmId
        )
        updateChainageAlarmSettings { current ->
            current.withSnoozedAlarm(alarmId)
        }
    }

    fun deleteChainageAlarm(alarmId: String) {
        CtecsNavigationTelemetryHub.sharedChainageAlarmEngine.resetAlarm(alarmId)
        com.example.navigation.ChainageAlarmFeedbackManager.cancelAlarmNotification(
            getApplication(),
            alarmId
        )
        if (_lastChainageAlarmEvent.value?.alarm?.id == alarmId) {
            com.example.navigation.ChainageAlarmFeedbackManager.stopActiveAlertPlayback()
            _lastChainageAlarmEvent.value = null
        }
        updateChainageAlarmSettings { current ->
            current.withoutAlarm(alarmId)
        }
    }

    fun resetChainageAlarmTriggers(alarmId: String? = null) {
        if (alarmId != null) {
            CtecsNavigationTelemetryHub.sharedChainageAlarmEngine.resetAlarm(alarmId)
        } else {
            CtecsNavigationTelemetryHub.sharedChainageAlarmEngine.reset()
        }
        updateChainageAlarmSettings { current ->
            current.withRearmedActiveAlarms(alarmId)
        }
    }

    fun triggerTestChainageAlarm(alarm: com.example.model.ChainageAlarmItem? = null): com.example.navigation.ChainageAlarmTriggerEvent {
        val currentSettings = _chainageAlarmSettings.value
        val sampleAlarm = alarm ?: currentSettings.alarms.firstOrNull { it.enabled }
            ?: currentSettings.alarms.firstOrNull()
            ?: com.example.model.ChainageAlarmItem(
                id = "test_preview",
                label = "Test Chainage",
                targetChainageMetres = 145_000L,
                sideFilter = com.example.model.ChainageAlarmSideFilter.LHS,
                directionFilter = com.example.model.ChainageAlarmDirectionFilter.FWD,
                stageDistancesMetres = listOf(500, 100, 0)
            )
        val evt = com.example.navigation.ChainageAlarmFeedbackManager.triggerTestAlarm(
            context = getApplication(),
            alarm = sampleAlarm,
            settings = currentSettings
        )
        _lastChainageAlarmEvent.value = evt
        CtecsNavigationTelemetryHub.recordChainageAlarmEvent(evt)
        return evt
    }

    fun computeChainageAlarmStatuses(): Map<String, com.example.navigation.ChainageAlarmLiveStatus> {
        val match = liveMatchResult.value
        return CtecsNavigationTelemetryHub.sharedChainageAlarmEngine.computeLiveStatusList(
            locationState = locationTracker.locationState.value,
            matchResult = match,
            routeData = activeRouteData.value,
            projectRoadSide = _projectProfile.value.roadSide,
            settings = _chainageAlarmSettings.value,
            smartDirectionState = match.smartDirectionState
        )
    }

    private fun updateHomeScreensaverState(transform: (HomeScreensaverSettings) -> HomeScreensaverSettings) {
        val (myVersion, snapshot) = synchronized(homeScreensaverMutationLock) {
            homeScreensaverWriteVersion += 1L
            val updated = transform(_homeScreensaverSettings.value)
            _homeScreensaverSettings.value = updated
            homeScreensaverWriteVersion to updated
        }
        CtecsNavigationTelemetryHub.updateTelemetry(screensaverSettings = snapshot)
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "screensaver_settings",
            sectionKey = "screensaver",
            valueSignature = snapshot.hashCode()
        ) {
            preferencesManager.executeSafeEdit {
                val (targetVersion, targetSnapshot) = synchronized(homeScreensaverMutationLock) {
                    if (homeScreensaverWriteVersion <= homeScreensaverFlushedVersion) return@executeSafeEdit
                    homeScreensaverWriteVersion to _homeScreensaverSettings.value
                }
                preferencesManager.updateHomeScreensaverSettings(targetSnapshot)
                synchronized(homeScreensaverMutationLock) {
                    if (targetVersion > homeScreensaverFlushedVersion) {
                        homeScreensaverFlushedVersion = targetVersion
                    }
                }
            }
        }
    }

    fun updateScreensaverSettings(transform: (HomeScreensaverSettings) -> HomeScreensaverSettings) {
        updateHomeScreensaverState(transform)
    }

    fun setScreensaverDisplayMode(mode: ScreensaverDisplayMode) {
        updateHomeScreensaverState { current ->
            when (mode) {
                ScreensaverDisplayMode.PORTRAIT -> current.selectPortrait()
                ScreensaverDisplayMode.LANDSCAPE -> current.selectLandscape()
                ScreensaverDisplayMode.MIRROR -> current.setMirrorEnabled(true)
            }
        }
    }

    fun setScreensaverMirrorEnabled(enabled: Boolean) {
        updateHomeScreensaverState { current ->
            current.setMirrorEnabled(enabled)
        }
    }

    fun setScreensaverAutoOrientationEnabled(enabled: Boolean) {
        updateHomeScreensaverState { current ->
            current.withAutoOrientation(enabled)
        }
    }

    fun setScreensaverActive(active: Boolean) {
        _isScreensaverActive.value = active
        if (!active) {
            val wasLowPower = _isScreensaverScreenOff.value || _isScreensaverAodActive.value
            _isScreensaverScreenOff.value = false
            _isScreensaverAodActive.value = false
            _screensaverSensorPosture.value = null
            if (wasLowPower && isAppForegrounded) {
                compassTracker.startTracking()
            }
        }
    }

    fun setScreensaverScreenOff(screenOff: Boolean, forcePureBlack: Boolean = false) {
        if (screenOff && _isScreensaverActive.value) {
            val cfg = _homeScreensaverSettings.value
            if (!forcePureBlack && cfg.aodEnabled && cfg.aodAutoActivateOnScreenOff) {
                _isScreensaverScreenOff.value = false
                _isScreensaverAodActive.value = true
                compassTracker.stopTracking()
                return
            }
            _isScreensaverAodActive.value = false
            _isScreensaverScreenOff.value = true
            // Pause compass/orientation hardware sensors during black Screen OFF mode to save battery
            // while keeping live GPS, chainage, speed, and KM Stone monitoring fully active.
            compassTracker.stopTracking()
        } else {
            _isScreensaverScreenOff.value = false
            if (!_isScreensaverAodActive.value && isAppForegrounded) {
                compassTracker.startTracking()
            }
        }
    }

    fun setScreensaverAodActive(active: Boolean) {
        val next = active && _isScreensaverActive.value && _homeScreensaverSettings.value.aodEnabled
        _isScreensaverAodActive.value = next
        if (next) {
            _isScreensaverScreenOff.value = false
            // Pause compass sensor during AMOLED AOD while keeping GPS & KM Stone monitoring live
            compassTracker.stopTracking()
        } else if (!_isScreensaverScreenOff.value && isAppForegrounded) {
            compassTracker.startTracking()
        }
    }

    fun toggleScreensaverAod() {
        setScreensaverAodActive(!_isScreensaverAodActive.value)
    }

    fun updateScreensaverSensorPosture(posture: com.example.ui.home.ScreensaverSensorPosture?) {
        _screensaverSensorPosture.value = posture
    }

    fun setScreensaverKeepScreenAwake(enabled: Boolean) {
        updateHomeScreensaverState { current ->
            current.withKeepScreenAwake(enabled)
        }
    }

    fun setScreensaverOrientationLocked(
        locked: Boolean,
        currentIsLandscape: Boolean? = null
    ) {
        updateHomeScreensaverState { current ->
            current.withOrientationLock(locked, currentIsLandscape)
        }
    }

    fun setScreensaverThemeMode(mode: com.example.model.ScreensaverThemeMode) {
        updateHomeScreensaverState { current ->
            current.withThemeMode(mode)
        }
    }

    fun toggleScreensaverMirrorQuickMode(
        enableMirror: Boolean,
        isCurrentlyLandscape: Boolean
    ) {
        updateHomeScreensaverState { current ->
            current.withMirrorQuickToggle(
                enableMirror = enableMirror,
                isCurrentlyLandscape = isCurrentlyLandscape
            )
        }
    }

    fun setScreensaverHudBrightness(brightness: Float) {
        updateHomeScreensaverState { current ->
            current.withHudBrightness(brightness)
        }
    }

    fun setHomeMiniMapOrientation(orientation: MiniMapOrientationMode) {
        updateHomeScreensaverState { current ->
            current.withOrientation(orientation)
        }
    }

    fun zoomInHomeMiniMap() {
        updateHomeScreensaverState { current ->
            current.withZoomIn()
        }
    }

    fun zoomOutHomeMiniMap() {
        updateHomeScreensaverState { current ->
            current.withZoomOut()
        }
    }

    fun setHomeMiniMapZoomLevel(zoom: Float) {
        updateHomeScreensaverState { current ->
            current.withZoomLevel(zoom)
        }
    }

    fun recenterHomeMiniMap() {
        updateHomeScreensaverState { current ->
            current.withRecenter()
        }
    }

    val miniMapViewDistancePreference: StateFlow<com.example.ui.map.MiniMapViewDistancePreference> =
        preferencesManager.miniMapViewDistanceFlow.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            preferencesManager.getInitialMiniMapViewDistance()
        )

    fun updateMiniMapViewDistance(preference: com.example.ui.map.MiniMapViewDistancePreference) {
        val sanitized = preference.copy(customDistanceMetres = preference.validatedCustomMetres)
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "mini_map_view_distance",
            sectionKey = "timestamp",
            valueSignature = sanitized.hashCode()
        ) {
            preferencesManager.executeSafeEdit {
                preferencesManager.updateMiniMapViewDistance(sanitized)
            }
        }
        // Recenter Home/Screensaver Mini Map so the new distance applies smoothly right away
        recenterHomeMiniMap()
    }

    fun setHomeMiniMapVisible(visible: Boolean) {
        updateHomeScreensaverState { current ->
            current.withMiniMapVisible(visible)
        }
    }

    fun setHomeMiniMapStyle(style: MiniMapStyle) {
        updateHomeScreensaverState { current ->
            current.withMiniMapStyle(style)
        }
        preferencesManager.launchSafeEdit {
            when (style) {
                MiniMapStyle.STANDARD -> {
                    preferencesManager.updateMapType("standard")
                    preferencesManager.updateMapTheme("system")
                }
                MiniMapStyle.SATELLITE -> {
                    preferencesManager.updateMapType("satellite")
                }
                MiniMapStyle.DARK -> {
                    preferencesManager.updateMapType("standard")
                    preferencesManager.updateMapTheme("dark")
                }
                MiniMapStyle.LIGHT -> {
                    preferencesManager.updateMapType("standard")
                    preferencesManager.updateMapTheme("light")
                }
            }
        }
    }

    private fun updateNavNotificationState(
        transform: (com.example.model.NavigationNotificationSettings) -> com.example.model.NavigationNotificationSettings
    ) {
        val (myVersion, snapshot) = synchronized(navNotifMutationLock) {
            navNotifWriteVersion += 1L
            val updated = transform(_navigationNotificationSettings.value)
            _navigationNotificationSettings.value = updated
            navNotifWriteVersion to updated
        }
        CtecsNavigationTelemetryHub.updateTelemetry(navigationNotificationSettings = snapshot)
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "navigation_notifications",
            sectionKey = "navigation_notifications",
            valueSignature = snapshot.hashCode()
        ) {
            preferencesManager.executeSafeEdit {
                val (targetVersion, targetSnapshot) = synchronized(navNotifMutationLock) {
                    if (navNotifWriteVersion <= navNotifFlushedVersion) return@executeSafeEdit
                    navNotifWriteVersion to _navigationNotificationSettings.value
                }
                preferencesManager.updateNavigationNotificationSettings(targetSnapshot)
                synchronized(navNotifMutationLock) {
                    if (targetVersion > navNotifFlushedVersion) {
                        navNotifFlushedVersion = targetVersion
                    }
                }
            }
        }
    }

    fun updateNavigationNotificationSettings(
        transform: (com.example.model.NavigationNotificationSettings) -> com.example.model.NavigationNotificationSettings
    ) {
        updateNavNotificationState(transform)
    }

    private fun syncBackgroundNavigationService() {
        val hasRoute = activeRouteData.value != null
        val alertCfg = _kmStoneAlertSettings.value
        val alarmCfg = _chainageAlarmSettings.value
        val navCfg = _navigationNotificationSettings.value

        // Dedicated KM Stone & Chainage Alarm Monitoring Foreground Service
        runCatching {
            val monitoringServiceActive = com.example.navigation.KmStoneMonitoringForegroundService
                .shouldServiceStayActive(alertCfg, alarmCfg, hasRoute)
            com.example.navigation.KmStoneMonitoringForegroundService.syncServiceState(
                getApplication(),
                monitoringServiceActive
            )
        }.onFailure {
            android.util.Log.e("MainViewModel", "Failed syncing monitoring service", it)
        }

        // Navigation Notification Foreground Service (only runs when Navigation Notification itself is enabled,
        // preventing redundant dual monitoring services when KM Stone Monitoring service is active or disabled)
        runCatching {
            LockScreenNavigationService.syncServiceState(getApplication(), navCfg.enabled)
        }.onFailure {
            android.util.Log.e("MainViewModel", "Failed syncing navigation notification service", it)
        }
    }

    fun setNavigationNotificationEnabled(enabled: Boolean) {
        updateNavNotificationState { current -> current.copy(enabled = enabled) }
        if (enabled) {
            startLocation()
        }
        syncBackgroundNavigationService()
    }

    fun resetNavigationNotificationSettings() {
        val defaults = com.example.model.NavigationNotificationSettings.defaultSettings()
        updateNavNotificationState { defaults }
        syncBackgroundNavigationService()
        showToast("Navigation notification settings reset", ToastType.SUCCESS)
    }

    fun resetScreensaverSettings() {
        val defaults = HomeScreensaverSettings.defaultSettings()
        updateHomeScreensaverState { defaults }
        preferencesManager.launchSafeEdit {
            preferencesManager.updateMapType("standard")
            preferencesManager.updateMapTheme("system")
        }
        showToast("Screensaver settings reset to defaults", ToastType.SUCCESS)
    }

    val cameraSettings: StateFlow<com.example.model.CameraSettings> = preferencesManager.cameraSettingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = preferencesManager.getInitialCameraSettings()
    )

    // Capture mode (PHOTO vs VIDEO)
    private val _captureMode = MutableStateFlow(preferencesManager.getInitialCaptureMode())
    val captureMode: StateFlow<com.example.model.CaptureMode> = _captureMode.asStateFlow()

    // Video recording states
    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _isRecordingPaused = MutableStateFlow(false)
    val isRecordingPaused: StateFlow<Boolean> = _isRecordingPaused.asStateFlow()

    private val _recordingDurationSeconds = MutableStateFlow(0)
    val recordingDurationSeconds: StateFlow<Int> = _recordingDurationSeconds.asStateFlow()

    val videoExportState: StateFlow<com.example.video.VideoExportState> =
        com.example.video.VideoExportManager.exportState

    private val _isExportingVideo = MutableStateFlow(false)
    val isExportingVideo: StateFlow<Boolean> = _isExportingVideo.asStateFlow()

    // Zoom & Exposure
    private val _currentZoomRatio = MutableStateFlow(preferencesManager.getInitialCameraSettings().defaultLensZoom)
    val currentZoomRatio: StateFlow<Float> = _currentZoomRatio.asStateFlow()

    private val _exposureCompensation = MutableStateFlow(preferencesManager.getInitialCameraSettings().exposureCompensationStep)
    val exposureCompensation: StateFlow<Int> = _exposureCompensation.asStateFlow()

    // Live Camera Capture Exposure Telemetry (tracks real sensor exposure for photo/video & UI readout)
    private val _captureExposureEvStops = MutableStateFlow(0f)
    val captureExposureEvStops: StateFlow<Float> = _captureExposureEvStops.asStateFlow()

    private val _captureExposureNormalized = MutableStateFlow(
        preferencesManager.getInitialCameraSettings().let { s ->
            if (s.autoBrightnessEnabled) CameraBrightnessEngine.NEUTRAL_EXPOSURE_LEVEL else s.manualPreviewBrightness
        }
    )
    val captureExposureNormalized: StateFlow<Float> = _captureExposureNormalized.asStateFlow()

    private val _captureExposureHardwareSupported = MutableStateFlow(true)
    val captureExposureHardwareSupported: StateFlow<Boolean> = _captureExposureHardwareSupported.asStateFlow()

    // Manual chainage override & calibration state (Single Centralized Engine: Stable & Dynamic modes)
    private val initialManualCalibration = preferencesManager.getInitialManualChainageCalibration()

    private val _manualCalibrationCommand = MutableStateFlow(initialManualCalibration)
    private val _liveManualCalibration = MutableStateFlow(initialManualCalibration)
    val manualChainageCalibration: StateFlow<com.example.model.ManualChainageCalibrationState> =
        _liveManualCalibration.asStateFlow()

    private val _manualChainage = MutableStateFlow<Chainage?>(
        initialManualCalibration.effectiveCurrentMetres?.takeIf { initialManualCalibration.isActive }?.let { Chainage(it) }
            ?: preferencesManager.getInitialManualChainageOverride()
    )
    val manualChainage: StateFlow<Chainage?> = _manualChainage.asStateFlow()

    private val _manualChainageText = MutableStateFlow<String?>(
        initialManualCalibration.effectiveDisplayChainage?.takeIf { initialManualCalibration.isActive }
            ?: preferencesManager.getInitialManualChainageText()
    )
    val manualChainageText: StateFlow<String?> = _manualChainageText.asStateFlow()

    @Volatile
    private var lastPersistedManualMetres: Long? = initialManualCalibration.currentChainageMetres
    @Volatile
    private var lastPersistedManualCalibrated: Boolean = initialManualCalibration.isDynamicAnchorCalibrated

    private val manualChainageMutationLock = Any()
    private var manualChainageWriteVersion: Long = 0L
    private var manualChainageFlushedVersion: Long = 0L

    val savedCustomChainages: StateFlow<List<String>> = preferencesManager.savedCustomChainagesFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = preferencesManager.getInitialSavedCustomChainages()
    )

    // Manual KMZ/KML Chainage Calibrations (±2 km coverage per route & alignment)
    private val _kmzCalibrationsMap = MutableStateFlow(preferencesManager.getInitialKmzCalibrations())
    val kmzCalibrationsMap: StateFlow<Map<String, KmzManualCalibration>> = _kmzCalibrationsMap.asStateFlow()

    private val initialLastReliableChainageSnapshot = preferencesManager.getInitialLastReliableChainageSnapshot()
    @Volatile
    private var lastPersistedReliableChainageMetres: Long? = initialLastReliableChainageSnapshot?.chainageMetres
    @Volatile
    private var lastPersistedReliableRouteId: String? = initialLastReliableChainageSnapshot?.routeId

    private val smartDirectionMutationLock = Any()
    private var smartDirectionWriteVersion: Long = 0L
    private var smartDirectionFlushedVersion: Long = 0L

    private val _smartDirectionPreferences = MutableStateFlow(preferencesManager.getInitialSmartDirectionPreferences())
    val smartDirectionPreferences: StateFlow<com.example.model.SmartDirectionPreferences> =
        _smartDirectionPreferences.asStateFlow()

    val directionLockMode: StateFlow<String> = _smartDirectionPreferences
        .map { it.internalDirectionMode }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = _smartDirectionPreferences.value.internalDirectionMode
        )

    val smartDirectionState: StateFlow<com.example.model.SmartDirectionState> =
        CtecsNavigationTelemetryHub.directionState

    private val progressionTracker = com.example.geo.ChainageProgressionTracker().apply {
        val dirPrefs = _smartDirectionPreferences.value
        if (dirPrefs.controlMode == com.example.model.DirectionControlMode.MANUAL_OVERRIDE &&
            !dirPrefs.normalizedManualSide.isNullOrBlank()
        ) {
            setManualSide(dirPrefs.normalizedManualSide!!)
        }
        if (initialLastReliableChainageSnapshot != null) {
            seedPersistedLastReliableChainage(
                routeId = initialLastReliableChainageSnapshot.routeId,
                snapshot = initialLastReliableChainageSnapshot
            )
        }
    }
    private val stuckChainageMonitor = StuckChainageMonitor()
    private val chainageIntegrityMonitor = com.example.geo.SmartChainageIntegrityMonitor()
    private val _chainageIntegrityResult = MutableStateFlow(
        com.example.model.ChainageIntegrityResult.initial()
    )
    val chainageIntegrityResult: StateFlow<com.example.model.ChainageIntegrityResult> =
        _chainageIntegrityResult.asStateFlow()

    private val _chainageIntegrityHistory = MutableStateFlow(
        preferencesManager.getInitialChainageIntegrityHistory()
    )
    val chainageIntegrityHistory: StateFlow<List<com.example.model.ChainageIntegrityDiagnosticEvent>> =
        _chainageIntegrityHistory.asStateFlow()

    fun clearChainageIntegrityHistory() {
        _chainageIntegrityHistory.value = emptyList()
        preferencesManager.launchSafeEdit {
            preferencesManager.clearChainageIntegrityHistory()
        }
    }

    private fun evaluateChainageIntegrityReadOnly(
        match: ChainageMatchResult,
        loc: LocationState
    ) {
        val output = chainageIntegrityMonitor.evaluate(
            locationState = loc,
            matchResult = match,
            routeData = activeRouteData.value,
            calibrations = routeKmzCalibrationsList.value,
            activeCalibration = activeKmzCalibration.value,
            manualState = _manualCalibrationCommand.value,
            preferredGpsAccuracyThresholdMetres = cameraSettings.value.gpsAccuracyThresholdMeters
        )
        if (!output.wasDuplicateUpdate) {
            _chainageIntegrityResult.value = output.result
        }
        val newEvent = output.diagnosticEvent
        if (newEvent != null) {
            val updated = (listOf(newEvent) + _chainageIntegrityHistory.value)
                .take(com.example.model.ChainageIntegrityDiagnosticEvent.MAX_HISTORY_ENTRIES)
            _chainageIntegrityHistory.value = updated
            preferencesManager.launchSafeEdit {
                preferencesManager.saveChainageIntegrityHistory(updated)
            }
        }
    }

    private var manualDirectionInactivityJob: Job? = null

    val selectedAlignmentId = MutableStateFlow<String?>(preferencesManager.getInitialSelectedAlignmentId())
    @Volatile
    private var lastCalculatedMatchResult: ChainageMatchResult? = null

    fun selectAlignment(alignmentId: String?) {
        selectedAlignmentId.value = alignmentId
        lastCalculatedMatchResult = null
        lastActiveCalibrationIdForHysteresis = null
        progressionTracker.resetAutoChainageFilterOnly()
        ChainageMatcher.resetJumpValidationState()
        stuckChainageMonitor.reset()
        CtecsNavigationTelemetryHub.sharedDirectionManager.onAlignmentChanged(
            routeId = activeRouteData.value?.id,
            alignmentId = alignmentId
        )
        preferencesManager.launchSafeEdit {
            preferencesManager.updateSelectedAlignmentId(alignmentId)
        }
        activeManagedProject.value?.let { currentProj ->
            centralizedProjectRepository.updateProject(
                currentProj.copy(selectedAlignmentId = alignmentId)
            )
        }
        val baseRoute = activeRouteData.value
        if (baseRoute != null) {
            val effRoute = if (alignmentId != null) baseRoute.copy(selectedAlignmentId = alignmentId) else baseRoute
            val seq = nextAlignmentMatchSequence()
            val refreshed = computeAutoMatchForState(
                loc = locationTracker.locationState.value,
                route = effRoute,
                calibrations = _kmzCalibrationsMap.value
            )
            commitAutoMatchIfLatest(
                sequence = seq,
                result = refreshed,
                route = effRoute,
                calibrations = _kmzCalibrationsMap.value
            )
        }
    }

    private val effectiveRouteFlow: Flow<RouteData?> = combine(activeRouteData, selectedAlignmentId) { route, selectedAlignId ->
        if (selectedAlignId != null && route != null) {
            route.copy(selectedAlignmentId = selectedAlignId)
        } else {
            route
        }
    }.distinctUntilChanged()

    // Dedicated CoroutineScope for conflated GPS & alignment matching
    private val calibrationMatchingScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var activeMatchingSubTaskJob: Job? = null
    private val _autoMatchStateFlow = MutableStateFlow(ChainageMatchResult.noRoute())
    private val alignmentMatchSequence = java.util.concurrent.atomic.AtomicLong(0L)
    private val latestCommittedMatchSequence = java.util.concurrent.atomic.AtomicLong(0L)

    private data class SequencedAutoMatch(
        val sequence: Long,
        val route: RouteData?,
        val calibrations: Map<String, KmzManualCalibration>,
        val result: ChainageMatchResult
    )

    internal fun nextAlignmentMatchSequence(): Long = alignmentMatchSequence.incrementAndGet()

    internal val currentAutoMatchSnapshot: ChainageMatchResult
        get() = _autoMatchStateFlow.value

    /**
     * Atomically commits [result] ONLY when [sequence] is at least as new as the latest committed
     * alignment match, preventing slower/out-of-order asynchronous GPS or calibration tasks from
     * overwriting newer live alignment/chainage state.
     */
    internal fun commitAutoMatchIfLatest(
        sequence: Long,
        result: ChainageMatchResult,
        route: RouteData? = null,
        calibrations: Map<String, KmzManualCalibration>? = null,
        syncDerived: Boolean = true
    ): Boolean {
        while (true) {
            val currentLatest = latestCommittedMatchSequence.get()
            if (sequence < currentLatest) {
                return false
            }
            if (latestCommittedMatchSequence.compareAndSet(currentLatest, sequence)) {
                break
            }
        }
        _autoMatchStateFlow.value = result
        if (syncDerived) {
            if (calibrations != null) {
                syncKmzCalibrationDerivedState(route, calibrations, result)
            } else {
                syncKmzCalibrationDerivedState(match = result)
            }
        }
        return true
    }

    private val _chainageCardRefreshState = MutableStateFlow(ChainageCardRefreshState.IDLE)
    val chainageCardRefreshState: StateFlow<ChainageCardRefreshState> = _chainageCardRefreshState.asStateFlow()
    private var homeChainageRefreshJob: Job? = null

    private val _smartRefreshStatus = MutableStateFlow(com.example.model.SmartRefreshStatus())
    val smartRefreshStatus: StateFlow<com.example.model.SmartRefreshStatus> = _smartRefreshStatus.asStateFlow()
    private val forceRefreshGeneration = java.util.concurrent.atomic.AtomicLong(0L)

    private val _homeGlobalRefreshState = MutableStateFlow(com.example.model.HomeGlobalRefreshState())
    val homeGlobalRefreshState: StateFlow<com.example.model.HomeGlobalRefreshState> = _homeGlobalRefreshState.asStateFlow()
    private val homeGlobalRefreshInFlight = java.util.concurrent.atomic.AtomicBoolean(false)
    private val homeGlobalRefreshGeneration = java.util.concurrent.atomic.AtomicLong(0L)
    private var homeGlobalRefreshJob: Job? = null
    private var homeGlobalRefreshResetJob: Job? = null

    private val _calibrationSelectionMode = MutableStateFlow(com.example.model.CalibrationSelectionMode.AUTOMATIC)
    val calibrationSelectionMode: StateFlow<com.example.model.CalibrationSelectionMode> = _calibrationSelectionMode.asStateFlow()

    private val _manualSelectedCalibrationId = MutableStateFlow<String?>(null)
    val manualSelectedCalibrationId: StateFlow<String?> = _manualSelectedCalibrationId.asStateFlow()

    private val _savedCalibrationAutoReuseNotice = MutableStateFlow<com.example.model.SavedCalibrationAutoReuseNotice?>(null)
    val savedCalibrationAutoReuseNotice: StateFlow<com.example.model.SavedCalibrationAutoReuseNotice?> =
        _savedCalibrationAutoReuseNotice.asStateFlow()

    private val _pendingImportedCalibrationReviews =
        MutableStateFlow<List<Pair<KmzManualCalibration, com.example.model.CalibrationValidationOutcome>>>(emptyList())
    val pendingImportedCalibrationReviews:
        StateFlow<List<Pair<KmzManualCalibration, com.example.model.CalibrationValidationOutcome>>> =
        _pendingImportedCalibrationReviews.asStateFlow()

    @Volatile
    private var lastActiveCalibrationIdForHysteresis: String? = null

    @Volatile
    private var lastAutoIngestedRouteSignature: String? = null

    private var stableCalibrationSampleCount: Int = 0
    private var lastStableSampleRouteId: String? = null
    private var lastStableSampleAlignmentId: String? = null
    private var lastStableSampleTimestampMs: Long = 0L

    private fun resolveActiveLaneOrDirectionHint(match: ChainageMatchResult = _autoMatchStateFlow.value): String? {
        val manualSide = _smartDirectionPreferences.value.normalizedManualSide
            ?.takeIf { _smartDirectionPreferences.value.controlMode == com.example.model.DirectionControlMode.MANUAL_OVERRIDE }
        if (!manualSide.isNullOrBlank()) return manualSide
        val smartDir = match.smartDirectionState
        if (smartDir != null) return smartDir.confirmedBinarySide
        return match.detectedSide.takeIf { it.equals("LHS", ignoreCase = true) || it.equals("RHS", ignoreCase = true) }
    }

    private fun resolveActiveProjectIdForCalibration(): String? {
        return activeManagedProject.value?.id?.takeIf { it.isNotBlank() }
            ?: _projectProfile.value.projectId.takeIf { it.isNotBlank() }
            ?: _projectProfile.value.highwayId.takeIf { it.isNotBlank() }
    }

    private fun resolveActiveKmzCalibrationSnapshot(
        route: RouteData? = activeRouteData.value,
        calibrations: Map<String, KmzManualCalibration> = _kmzCalibrationsMap.value,
        match: ChainageMatchResult = _autoMatchStateFlow.value
    ): KmzManualCalibration? {
        if (route == null) return null
        val effRoute = selectedAlignmentId.value?.let { route.copy(selectedAlignmentId = it) } ?: route
        val currentDist = match.distanceAlongAlignmentMetres
            .takeIf { match.confidence != com.example.model.MatchConfidence.NO_MATCH }
        val rawMm = match.effectiveRawPreciseMillimetres
            ?: match.rawUncorrectedChainage?.totalMillimetres
            ?: match.chainage?.takeIf { match.source == ChainageSource.KMZ }?.totalMillimetres
        return KmzCalibrationEngine.findCalibrationForMatch(
            calibrations = calibrations,
            routeData = effRoute,
            matchedAlignmentId = match.matchedAlignmentId,
            matchedAlignmentName = match.matchedAlignmentName,
            currentDistanceAlongMetres = currentDist,
            previousActiveCalibrationId = lastActiveCalibrationIdForHysteresis,
            selectionMode = _calibrationSelectionMode.value,
            manualSelectedCalibrationId = _manualSelectedCalibrationId.value,
            activeLaneOrDirection = resolveActiveLaneOrDirectionHint(match),
            activeProjectId = resolveActiveProjectIdForCalibration(),
            rawChainageMillimetres = rawMm
        ).first
    }

    private fun resolveRouteKmzCalibrationsListSnapshot(
        route: RouteData? = activeRouteData.value,
        calibrations: Map<String, KmzManualCalibration> = _kmzCalibrationsMap.value
    ): List<KmzManualCalibration> {
        return if (route == null) {
            calibrations.values
                .distinctBy { it.id }
                .sortedByDescending { it.updatedAtMs }
        } else {
            KmzCalibrationEngine.listCalibrationsForRoute(
                calibrations = calibrations,
                routeId = route.id
            )
        }
    }

    private val _activeKmzCalibration = MutableStateFlow<KmzManualCalibration?>(
        resolveActiveKmzCalibrationSnapshot()
    )
    val activeKmzCalibration: StateFlow<KmzManualCalibration?> = _activeKmzCalibration.asStateFlow()

    private val _routeKmzCalibrationsList = MutableStateFlow<List<KmzManualCalibration>>(
        resolveRouteKmzCalibrationsListSnapshot()
    )
    val routeKmzCalibrationsList: StateFlow<List<KmzManualCalibration>> = _routeKmzCalibrationsList.asStateFlow()

    private val _smartCalibrationNavSummary = MutableStateFlow(com.example.model.SmartCalibrationNavSummary())
    val smartCalibrationNavSummary: StateFlow<com.example.model.SmartCalibrationNavSummary> =
        _smartCalibrationNavSummary.asStateFlow()

    private fun resolveIsTravelDecreasingAlongAlignment(
        route: RouteData?,
        match: ChainageMatchResult
    ): Boolean {
        val targetAlign = route?.let {
            KmzCalibrationEngine.resolveEffectiveAlignment(
                routeData = it,
                alignmentId = match.matchedAlignmentId.takeIf { id -> id.isNotBlank() },
                alignmentName = match.matchedAlignmentName.takeIf { name -> name.isNotBlank() }
            )
        }
        val isAlignDecreasing = KmzCalibrationEngine.isDecreasingAlignment(route, targetAlign)
        val isReverseChainage = match.travelDirection == com.example.model.TravelChainageDirection.REVERSE
        return if (isAlignDecreasing) !isReverseChainage else isReverseChainage
    }

    private fun syncKmzCalibrationDerivedState(
        route: RouteData? = activeRouteData.value,
        calibrations: Map<String, KmzManualCalibration> = _kmzCalibrationsMap.value,
        match: ChainageMatchResult = _autoMatchStateFlow.value
    ) {
        val effRoute = if (route != null && selectedAlignmentId.value != null) {
            route.copy(selectedAlignmentId = selectedAlignmentId.value)
        } else {
            route
        }
        val activeResolved = resolveActiveKmzCalibrationSnapshot(effRoute, calibrations, match)
        _activeKmzCalibration.value = activeResolved
        _routeKmzCalibrationsList.value = resolveRouteKmzCalibrationsListSnapshot(effRoute, calibrations)

        val previousSummaryForSameRoute = _smartCalibrationNavSummary.value.takeIf { prev ->
            effRoute != null && prev.activeCalibration?.routeId == effRoute.id
        }
        val liveGpsAccuracy = locationTracker.locationState.value.accuracy
            .takeIf { it.isFinite() && it > 0f }
            ?: match.gpsAccuracy

        val navSummary = KmzCalibrationEngine.resolveCalibrationNavigationSummary(
            routeData = effRoute,
            calibrations = calibrations,
            matchResult = match,
            selectionMode = _calibrationSelectionMode.value,
            manualSelectedCalibrationId = _manualSelectedCalibrationId.value,
            previousActiveCalibrationId = lastActiveCalibrationIdForHysteresis,
            isTravelDecreasing = resolveIsTravelDecreasingAlongAlignment(effRoute, match),
            activeLaneOrDirection = resolveActiveLaneOrDirectionHint(match),
            activeProjectId = resolveActiveProjectIdForCalibration(),
            gpsAccuracyMetres = liveGpsAccuracy,
            lastValidSummary = previousSummaryForSameRoute
        )
        if (navSummary.isSmartCalibrationActive && navSummary.activeCalibration != null) {
            lastActiveCalibrationIdForHysteresis = navSummary.activeCalibration.id
        } else if (!navSummary.isSmartCalibrationActive && !navSummary.isGpsTemporarilyLostPreserved) {
            lastActiveCalibrationIdForHysteresis = null
        }
        _smartCalibrationNavSummary.value = navSummary
        CtecsNavigationTelemetryHub.updateTelemetry(kmzCalibrations = calibrations)
    }

    val calibrationSuggestionState: StateFlow<com.example.model.KmzCalibrationSuggestion> = combine(
        effectiveRouteFlow,
        _autoMatchStateFlow,
        locationState,
        _kmzCalibrationsMap
    ) { route, match, loc, calibrations ->
        KmzCalibrationEngine.evaluateCalibrationSuggestion(
            routeData = route,
            matchResult = match,
            gpsPoint = loc.point,
            gpsAccuracyMetres = loc.accuracy,
            calibrations = calibrations,
            stableSampleCount = stableCalibrationSampleCount.coerceAtLeast(1)
        )
    }.stateIn(
        scope = calibrationMatchingScope,
        started = SharingStarted.Eagerly,
        initialValue = KmzCalibrationEngine.evaluateCalibrationSuggestion(
            routeData = activeRouteData.value,
            matchResult = _autoMatchStateFlow.value,
            gpsPoint = locationTracker.locationState.value.point,
            gpsAccuracyMetres = locationTracker.locationState.value.accuracy,
            calibrations = _kmzCalibrationsMap.value,
            stableSampleCount = 0
        )
    )

    private fun applyKmzCalibrationToMatch(
        kmzMatch: ChainageMatchResult,
        rawKmzChainage: Chainage,
        route: RouteData,
        calibrations: Map<String, KmzManualCalibration>
    ): ChainageMatchResult {
        val normalizedMatch = if (kmzMatch.rawUncorrectedChainage == null) {
            kmzMatch.copy(rawUncorrectedChainage = rawKmzChainage)
        } else {
            kmzMatch
        }
        val activeLane = resolveActiveLaneOrDirectionHint(normalizedMatch)
        val activeProj = resolveActiveProjectIdForCalibration()
        val isTravelDecreasing = resolveIsTravelDecreasingAlongAlignment(route, normalizedMatch)
        val calibrated = KmzCalibrationEngine.applyCalibrationToMatchResult(
            kmzMatch = normalizedMatch,
            routeData = route,
            calibrations = calibrations,
            previousActiveCalibrationId = lastActiveCalibrationIdForHysteresis,
            selectionMode = _calibrationSelectionMode.value,
            manualSelectedCalibrationId = _manualSelectedCalibrationId.value,
            activeLaneOrDirection = activeLane,
            activeProjectId = activeProj,
            isTravelDecreasingAlongAlignment = isTravelDecreasing
        )
        if (calibrated.source == ChainageSource.CUSTOM_CORRECTION &&
            calibrated.calibrationValidationStatus == com.example.model.KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE.name
        ) {
            val rawMmForLookup = calibrated.effectiveRawPreciseMillimetres
                ?: calibrated.rawUncorrectedChainage?.totalMillimetres
                ?: rawKmzChainage.totalMillimetres
            val matchedCal = KmzCalibrationEngine.findCalibrationForMatch(
                calibrations = calibrations,
                routeData = route,
                matchedAlignmentId = calibrated.matchedAlignmentId,
                matchedAlignmentName = calibrated.matchedAlignmentName,
                currentDistanceAlongMetres = calibrated.distanceAlongAlignmentMetres,
                previousActiveCalibrationId = lastActiveCalibrationIdForHysteresis,
                selectionMode = _calibrationSelectionMode.value,
                manualSelectedCalibrationId = _manualSelectedCalibrationId.value,
                activeLaneOrDirection = activeLane,
                activeProjectId = activeProj,
                rawChainageMillimetres = rawMmForLookup
            ).first
            if (matchedCal != null) {
                lastActiveCalibrationIdForHysteresis = matchedCal.id
            }
        } else if (calibrated.calibrationValidationStatus == com.example.model.KmzCalibrationCoverageStatus.OUTSIDE_2KM_RANGE.name ||
            calibrated.calibrationValidationStatus == com.example.model.KmzCalibrationCoverageStatus.ALIGNMENT_MISMATCH.name
        ) {
            lastActiveCalibrationIdForHysteresis = null
        }
        return calibrated
    }

    private fun maybePersistLastReliableSnapshot(route: RouteData, result: ChainageMatchResult) {
        val ch = result.chainage ?: return
        if (result.isUncertain || result.isGpsStaleOrUnavailable || result.confidence == com.example.model.MatchConfidence.NO_MATCH) return
        val preciseMm = result.effectivePreciseMillimetres ?: ch.totalMillimetres
        val rawPreciseMm = result.effectiveRawPreciseMillimetres ?: (result.rawUncorrectedChainage ?: ch).totalMillimetres
        val prevMetres = lastPersistedReliableChainageMetres
        val prevRouteId = lastPersistedReliableRouteId
        if (prevRouteId != route.id || prevMetres == null || kotlin.math.abs(ch.metres - prevMetres) >= 10L) {
            lastPersistedReliableRouteId = route.id
            lastPersistedReliableChainageMetres = ch.metres
            val snapshot = LastReliableChainageSnapshot(
                routeId = route.id,
                chainageMetres = ch.metres,
                rawChainageMetres = (result.rawUncorrectedChainage ?: ch).metres,
                alignmentName = result.matchedAlignmentName,
                distanceAlongMetres = result.distanceAlongAlignmentMetres,
                detectedSide = result.smartDirectionState?.confirmedSide
                    ?: result.detectedSide.takeIf { it.equals("LHS", ignoreCase = true) || it.equals("RHS", ignoreCase = true) }
                    ?: "Unknown",
                sourceName = result.source.name,
                timestampMs = result.timestamp.takeIf { it > 0L } ?: System.currentTimeMillis(),
                preciseChainageMillimetres = preciseMm,
                rawPreciseChainageMillimetres = rawPreciseMm
            )
            preferencesManager.launchSafeEdit {
                preferencesManager.updateLastReliableChainageSnapshot(snapshot)
            }
        }
    }

    private fun resolveGpsStatusLabel(loc: LocationState): String {
        return when (loc.status) {
            LocationStatus.DISABLED -> "GPS Disabled"
            LocationStatus.PERMISSION_DENIED -> "GPS Permission Required"
            LocationStatus.STALE -> "GPS Signal Stale"
            LocationStatus.ACQUIRING -> "Acquiring GPS Signal"
            LocationStatus.IDLE -> "GPS Idle"
            LocationStatus.POOR_ACCURACY -> if (loc.accuracy.isFinite() && loc.accuracy > 0f) {
                "Weak GPS (${loc.accuracy.toInt()} m)"
            } else {
                "Weak GPS Signal"
            }
            LocationStatus.READY -> "GPS Active"
        }
    }

    private fun isGpsLocationUnavailableOrInvalid(loc: LocationState): Boolean {
        val pt = loc.point ?: return true
        if (!pt.latitude.isFinite() || !pt.longitude.isFinite()) return true
        if (pt.latitude !in -90.0..90.0 || pt.longitude !in -180.0..180.0) return true
        if (pt.latitude == 0.0 && pt.longitude == 0.0) return true
        if (!loc.accuracy.isFinite() || loc.accuracy < 0f) return true
        return loc.status == LocationStatus.STALE ||
            loc.status == LocationStatus.DISABLED ||
            loc.status == LocationStatus.PERMISSION_DENIED ||
            loc.status == LocationStatus.IDLE ||
            loc.status == LocationStatus.ACQUIRING
    }

    private fun computeAutoMatchForState(
        loc: LocationState,
        route: RouteData?,
        calibrations: Map<String, KmzManualCalibration>
    ): ChainageMatchResult {
        val gpsStatusLabel = resolveGpsStatusLabel(loc)
        val fixTimestamp = if (loc.lastFixTime > 0L) loc.lastFixTime else System.currentTimeMillis()

        // Priority 3: GPS Unavailable, Stale, or Invalid -> retain last valid chainage with clear GPS status indicator;
        // NEVER recalculate from stale or invalid coordinates.
        if (isGpsLocationUnavailableOrInvalid(loc)) {
            val retained = lastCalculatedMatchResult?.takeIf {
                it.chainage != null && it.confidence != com.example.model.MatchConfidence.NO_MATCH
            }
            if (retained != null) {
                val retainedDir = evaluateAndPublishSmartDirection(loc, retained, route)
                return retained.copy(
                    isUncertain = true,
                    isGpsStaleOrUnavailable = true,
                    gpsAvailabilityStatus = gpsStatusLabel,
                    gpsAccuracy = loc.accuracy,
                    statusMessage = "$gpsStatusLabel – Retaining Last Valid Chainage",
                    lastReliableChainage = retained.chainage,
                    detectedSide = retainedDir.confirmedSide ?: "Unknown",
                    smartDirectionState = retainedDir,
                    timestamp = fixTimestamp
                )
            }
            val baseNoGps = ChainageMatchResult.noRoute(loc.accuracy).copy(
                source = ChainageSource.GPS,
                timestamp = fixTimestamp,
                isGpsStaleOrUnavailable = true,
                gpsAvailabilityStatus = gpsStatusLabel,
                statusMessage = "$gpsStatusLabel – Waiting for valid GPS"
            )
            val dirState = evaluateAndPublishSmartDirection(loc, baseNoGps, route)
            return baseNoGps.copy(
                detectedSide = dirState.confirmedSide ?: "Unknown",
                smartDirectionState = dirState
            )
        }

        // Tier 4 fallback if no route loaded
        if (route == null || (route.markers.isEmpty() && route.alignments.isEmpty())) {
            val baseNoRoute = ChainageMatchResult(
                projectedPoint = loc.point,
                confidence = com.example.model.MatchConfidence.NO_MATCH,
                gpsAccuracy = loc.accuracy,
                statusMessage = "No route loaded ($gpsStatusLabel)",
                timestamp = fixTimestamp,
                source = ChainageSource.GPS,
                gpsAvailabilityStatus = gpsStatusLabel,
                isGpsStaleOrUnavailable = false
            )
            val dirState = evaluateAndPublishSmartDirection(loc, baseNoRoute, null)
            return baseNoRoute.copy(
                detectedSide = dirState.confirmedSide ?: "Unknown",
                smartDirectionState = dirState
            )
        }

        // Resolve Direct LHS/RHS carriageway lock & project-configured lateral offsets
        val dirPrefsSnapshot = _smartDirectionPreferences.value
        val activePreferredSide = if (dirPrefsSnapshot.controlMode == com.example.model.DirectionControlMode.MANUAL_OVERRIDE) {
            dirPrefsSnapshot.normalizedManualSide?.takeIf { it == "LHS" || it == "RHS" }
        } else {
            null
        }
        val projectGpsCfg = centralizedProjectRepository.activeProject.value?.gpsDirectionConfig
        val configuredLhsOffsetM = projectGpsCfg?.lhsLateralOffsetMetres ?: 0.0
        val configuredRhsOffsetM = projectGpsCfg?.rhsLateralOffsetMetres ?: 0.0

        // Calculate original KMZ alignment match with precision nearest-segment, carriageway priority & continuity
        val kmzMatch = ChainageMatcher.match(
            gpsPoint = loc.point!!,
            gpsAccuracy = loc.accuracy,
            bearing = loc.bearing,
            routeData = route,
            previousResult = lastCalculatedMatchResult,
            fixTimeMs = fixTimestamp,
            preferredCarriagewaySide = activePreferredSide,
            configuredLhsOffsetMetres = configuredLhsOffsetM,
            configuredRhsOffsetMetres = configuredRhsOffsetM
        )

        val rawKmzChainage = kmzMatch.chainage

        if (kmzMatch.confidence == com.example.model.MatchConfidence.NO_MATCH || rawKmzChainage == null) {
            val stabilized = progressionTracker.processResult(kmzMatch, route.id, speedMps = loc.speed)
            val exactAlignmentOffset = ChainageMatcher.computeNearestAlignmentOffsetMetres(
                gpsPoint = loc.point!!,
                routeData = route,
                selectedAlignmentId = route.selectedAlignmentId,
                preferredCarriagewaySide = activePreferredSide,
                configuredLhsOffsetMetres = configuredLhsOffsetM,
                configuredRhsOffsetMetres = configuredRhsOffsetM
            )
            val dirState = evaluateAndPublishSmartDirection(loc, stabilized, route)
            val enrichedNoMatch = stabilized.copy(
                offsetMetres = exactAlignmentOffset ?: stabilized.offsetMetres,
                detectedSide = dirState.confirmedSide ?: "Unknown",
                smartDirectionState = dirState,
                source = ChainageSource.GPS,
                rawUncorrectedChainage = null,
                rawPreciseChainageMillimetres = null,
                gpsAvailabilityStatus = gpsStatusLabel,
                isGpsStaleOrUnavailable = false,
                timestamp = fixTimestamp
            )
            lastCalculatedMatchResult = enrichedNoMatch
            return enrichedNoMatch
        }

        val finalResult = applyKmzCalibrationToMatch(
            kmzMatch = kmzMatch,
            rawKmzChainage = rawKmzChainage,
            route = route,
            calibrations = calibrations
        )

        val stabilized = progressionTracker.processResult(finalResult, route.id, speedMps = loc.speed)
        lastCalculatedMatchResult = stabilized

        // Smart stuck-chainage detection: detect valid displaced GPS updates >= 12m with unchanged chainage
        // without triggering false positives when device is legitimately stationary (< 4.5m).
        val isManualActive = _manualChainage.value != null || !_manualChainageText.value.isNullOrBlank()
        val stuckDecision = stuckChainageMonitor.evaluate(
            gpsPoint = loc.point,
            fixTimeMs = loc.lastFixTime,
            matchResult = stabilized,
            routeId = route.id,
            isManualOverride = isManualActive
        )
        if (stuckDecision.isStuck) {
            progressionTracker.resetChainageFilter()
            lastCalculatedMatchResult = null
            val recoveredKmz = ChainageMatcher.match(
                gpsPoint = loc.point,
                gpsAccuracy = loc.accuracy,
                bearing = loc.bearing,
                routeData = route,
                previousResult = null,
                fixTimeMs = loc.lastFixTime,
                preferredCarriagewaySide = activePreferredSide,
                configuredLhsOffsetMetres = configuredLhsOffsetM,
                configuredRhsOffsetMetres = configuredRhsOffsetM
            )
            val recoveredRaw = recoveredKmz.chainage
            val preRecovered = if (recoveredKmz.confidence != com.example.model.MatchConfidence.NO_MATCH && recoveredRaw != null) {
                applyKmzCalibrationToMatch(
                    kmzMatch = recoveredKmz,
                    rawKmzChainage = recoveredRaw,
                    route = route,
                    calibrations = calibrations
                )
            } else {
                recoveredKmz.copy(
                    source = ChainageSource.GPS,
                    rawUncorrectedChainage = null
                )
            }
            val recoveredStabilized = progressionTracker.processResult(preRecovered, route.id, speedMps = loc.speed)
            val recoveredDir = evaluateAndPublishSmartDirection(loc, recoveredStabilized, route)
            val enrichedRecovered = recoveredStabilized.copy(
                detectedSide = recoveredDir.confirmedSide ?: "Unknown",
                smartDirectionState = recoveredDir,
                gpsAvailabilityStatus = gpsStatusLabel,
                isGpsStaleOrUnavailable = false,
                timestamp = fixTimestamp
            )
            lastCalculatedMatchResult = enrichedRecovered
            _autoMatchStateFlow.value = enrichedRecovered
            maybePersistLastReliableSnapshot(route, enrichedRecovered)
            return enrichedRecovered
        }

        // Track consecutive stable GPS samples for the Smart Calibration Suggestion Engine
        val isReliableEligibleFix = loc.accuracy in 0.01f..KmzCalibrationEngine.MAX_SUGGESTION_GPS_ACCURACY_METRES &&
            !stabilized.isUncertain &&
            stabilized.confidence != com.example.model.MatchConfidence.NO_MATCH &&
            kotlin.math.abs(stabilized.offsetMetres) <= KmzCalibrationEngine.MAX_SUGGESTION_LATERAL_OFFSET_METRES
        if (isReliableEligibleFix) {
            val sameContext = lastStableSampleRouteId == route.id &&
                lastStableSampleAlignmentId == stabilized.matchedAlignmentId
            val distinctTimestamp = loc.lastFixTime <= 0L || loc.lastFixTime != lastStableSampleTimestampMs
            stableCalibrationSampleCount = if (!sameContext) {
                1
            } else if (distinctTimestamp) {
                (stableCalibrationSampleCount + 1).coerceAtMost(20)
            } else {
                stableCalibrationSampleCount.coerceAtLeast(2)
            }
            lastStableSampleRouteId = route.id
            lastStableSampleAlignmentId = stabilized.matchedAlignmentId
            lastStableSampleTimestampMs = loc.lastFixTime
        } else {
            stableCalibrationSampleCount = 0
        }

        val dirState = evaluateAndPublishSmartDirection(loc, stabilized, route)
        val enrichedResult = stabilized.copy(
            detectedSide = dirState.confirmedSide ?: "Unknown",
            smartDirectionState = dirState,
            gpsAvailabilityStatus = gpsStatusLabel,
            isGpsStaleOrUnavailable = false,
            timestamp = fixTimestamp
        )
        lastCalculatedMatchResult = enrichedResult
        maybePersistLastReliableSnapshot(route, enrichedResult)
        return enrichedResult
    }

    /**
     * Runs the single shared [com.example.navigation.SmartDirectionManager], publishes the result
     * to [CtecsNavigationTelemetryHub], and updates in-memory profile & active survey road side ONLY
     * when explicit AUTO mode is active (never overwriting a locked manual LHS/RHS override).
     */
    private fun evaluateAndPublishSmartDirection(
        loc: LocationState,
        matchResult: ChainageMatchResult,
        route: RouteData?
    ): com.example.model.SmartDirectionState {
        val prefs = _smartDirectionPreferences.value
        val dirState = CtecsNavigationTelemetryHub.sharedDirectionManager.evaluate(
            locationState = loc,
            matchResult = matchResult,
            routeData = route,
            preferences = prefs
        )
        CtecsNavigationTelemetryHub.updateTelemetry(directionState = dirState)

        // Strict Manual Override Lock: NEVER auto-switch manual LHS/RHS back to AUTO and
        // NEVER overwrite ProjectProfile roadSide while manual override is locked.
        val isManualLocked = prefs.controlMode == com.example.model.DirectionControlMode.MANUAL_OVERRIDE ||
            dirState.isManualOverride

        val confirmedBinary = dirState.confirmedBinarySide
        if (!isManualLocked && confirmedBinary != null) {
            val detectedEnum = RoadSide.fromString(confirmedBinary)
            if (_projectProfile.value.roadSide != detectedEnum) {
                _projectProfile.update { it.copy(roadSide = detectedEnum) }
            }
            // Keep active survey session synchronized with confirmed auto direction
            val activeSurvey = surveyManager.activeSession.value
            if (activeSurvey != null && activeSurvey.status == com.example.survey.model.SurveyStatus.RECORDING) {
                val surveySide = if (confirmedBinary == "LHS") {
                    com.example.survey.model.RoadSide.LHS
                } else {
                    com.example.survey.model.RoadSide.RHS
                }
                if (activeSurvey.roadSide != surveySide) {
                    viewModelScope.launch {
                        surveyManager.updateRoadSide(surveySide)
                    }
                }
            }
        }

        return dirState
    }

    /**
     * Manual direction lock never expires automatically; ensure no legacy inactivity job runs.
     */
    private fun scheduleManualDirectionInactivityWatcher() {
        manualDirectionInactivityJob?.cancel()
        manualDirectionInactivityJob = null
    }

    /**
     * Starts or restarts the dedicated conflated GPS alignment matching sub-task without requiring
     * a full application refresh or screen navigation.
     */
    fun restartCalibrationMatchingSubTask(reason: String = "Manual diagnostic restart") {
        activeMatchingSubTaskJob?.cancel()
        activeMatchingSubTaskJob = calibrationMatchingScope.launch {
            combine(
                locationState,
                effectiveRouteFlow,
                _kmzCalibrationsMap,
                _smartDirectionPreferences,
                combine(_calibrationSelectionMode, _manualSelectedCalibrationId) { m, id -> m to id }
            ) { loc, route, calibrations, _, _ ->
                val seq = nextAlignmentMatchSequence()
                val res = computeAutoMatchForState(loc, route, calibrations)
                SequencedAutoMatch(seq, route, calibrations, res)
            }.conflate().collect { sequenced ->
                commitAutoMatchIfLatest(
                    sequence = sequenced.sequence,
                    result = sequenced.result,
                    route = sequenced.route,
                    calibrations = sequenced.calibrations
                )
            }
        }
    }

    // Unified live match result with strict 4-tier priority across Home Page, Camera, and Media Watermarks:
    // 1. MANUAL (Direction-aware Continue Stable Chainage OR Dynamic Chainage Correction)
    // 2. CUSTOM CORRECTION (within valid KMZ correction coverage)
    // 3. KMZ (original imported KMZ chainage)
    // 4. GPS (unmatched fallback)
    val liveMatchResult: StateFlow<ChainageMatchResult> = combine(
        _autoMatchStateFlow,
        _manualCalibrationCommand
    ) { autoResult, calCommand ->
        if (calCommand.isActive && calCommand.effectiveCurrentMetres != null) {
            val lockedMm = calCommand.effectiveAnchorMillimetres
                ?: calCommand.effectiveCurrentMillimetres
                ?: (calCommand.effectiveCurrentMetres!! * Chainage.MILLIMETRES_PER_METRE)
            val lockedChainage = Chainage.fromMillimetres(lockedMm)
            val lockedDisplay = calCommand.anchorFormattedText
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { Chainage.sanitizeDisplayChainageText(it) }
                ?: Chainage.formatStandardFromMillimetres(lockedMm)
            autoResult.copy(
                chainage = lockedChainage,
                preciseChainageMillimetres = lockedMm,
                customChainageText = lockedDisplay,
                confidence = com.example.model.MatchConfidence.HIGH,
                isManual = true,
                isUncertain = false,
                source = ChainageSource.MANUAL,
                lastReliableChainage = lockedChainage,
                rawUncorrectedChainage = autoResult.rawUncorrectedChainage ?: autoResult.chainage,
                rawPreciseChainageMillimetres = autoResult.effectiveRawPreciseMillimetres ?: autoResult.effectivePreciseMillimetres,
                statusMessage = "Manual Chainage ($lockedDisplay)",
                manualChainageMode = calCommand.mode,
                travelDirection = calCommand.travelDirection,
                manualCalibrationAnchorMetres = calCommand.anchorChainageMetres ?: lockedChainage.metres,
                manualCalibrationOffsetMetres = calCommand.computedOffsetMetres,
                isManualCalibrationPendingGps = false
            )
        } else {
            autoResult
        }
    }.stateIn(
        scope = calibrationMatchingScope,
        started = SharingStarted.Eagerly,
        initialValue = if (initialManualCalibration.isActive && initialManualCalibration.effectiveCurrentMetres != null) {
            val initMm = initialManualCalibration.effectiveAnchorMillimetres
                ?: initialManualCalibration.effectiveCurrentMillimetres
                ?: (initialManualCalibration.effectiveCurrentMetres!! * Chainage.MILLIMETRES_PER_METRE)
            val initCh = Chainage.fromMillimetres(initMm)
            val initDisplay = initialManualCalibration.anchorFormattedText
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { Chainage.sanitizeDisplayChainageText(it) }
                ?: Chainage.formatStandardFromMillimetres(initMm)
            ChainageMatchResult.manual(
                chainage = initCh,
                customText = initDisplay,
                preciseMillimetres = initMm
            ).copy(
                manualChainageMode = initialManualCalibration.mode,
                travelDirection = initialManualCalibration.travelDirection,
                manualCalibrationAnchorMetres = initialManualCalibration.anchorChainageMetres,
                manualCalibrationOffsetMetres = initialManualCalibration.computedOffsetMetres,
                isManualCalibrationPendingGps = false
            )
        } else {
            ChainageMatchResult.noRoute()
        }
    )

    val cameraMatchResult: StateFlow<ChainageMatchResult> = liveMatchResult

    // Photos list
    val allPhotos: StateFlow<List<PhotoRecordEntity>> = photoRepository.allPhotos.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    // Camera settings in UI
    private val _flashMode = MutableStateFlow(preferencesManager.getInitialFlashMode())
    val flashMode: StateFlow<com.example.model.CameraFlashMode> = _flashMode.asStateFlow()

    private val _isFlashOn = MutableStateFlow(_flashMode.value != com.example.model.CameraFlashMode.OFF)
    val isFlashOn: StateFlow<Boolean> = _isFlashOn.asStateFlow()

    private val _isFrontCamera = MutableStateFlow(preferencesManager.getInitialIsFrontCamera())
    val isFrontCamera: StateFlow<Boolean> = _isFrontCamera.asStateFlow()

    private val _isCapturing = MutableStateFlow(false)
    val isCapturing: StateFlow<Boolean> = _isCapturing.asStateFlow()

    private val _lastCapturedPhoto = MutableStateFlow<PhotoRecordEntity?>(null)
    val lastCapturedPhoto: StateFlow<PhotoRecordEntity?> = _lastCapturedPhoto.asStateFlow()

    // Instant UI animation triggers whenever a new photo is added to Gallery (never blocks capture/saving)
    private val _galleryPhotoAddedPulse = MutableStateFlow(0L)
    val galleryPhotoAddedPulse: StateFlow<Long> = _galleryPhotoAddedPulse.asStateFlow()

    private val _recentlyAddedPhotoId = MutableStateFlow<Long?>(null)
    val recentlyAddedPhotoId: StateFlow<Long?> = _recentlyAddedPhotoId.asStateFlow()

    fun notifyPhotoAddedToGallery(photoId: Long?) {
        _recentlyAddedPhotoId.value = photoId
        _galleryPhotoAddedPulse.value = _galleryPhotoAddedPulse.value + 1L
    }

    fun clearRecentlyAddedPhotoHighlight() {
        _recentlyAddedPhotoId.value = null
    }

    // Dialog states
    private val _showManualChainageDialog = MutableStateFlow(false)
    val showManualChainageDialog: StateFlow<Boolean> = _showManualChainageDialog.asStateFlow()

    private val _isImportingRoute = MutableStateFlow(false)
    val isImportingRoute: StateFlow<Boolean> = _isImportingRoute.asStateFlow()

    private val _pendingMediaDeleteRequest = MutableStateFlow<PendingMediaDeleteRequest?>(null)
    val pendingMediaDeleteRequest: StateFlow<PendingMediaDeleteRequest?> = _pendingMediaDeleteRequest.asStateFlow()

    private val _isDeletingMedia = MutableStateFlow(false)
    val isDeletingMedia: StateFlow<Boolean> = _isDeletingMedia.asStateFlow()

    private val inFlightDeleteKeys = mutableSetOf<String>()

    init {
        // Synchronize authoritative in-memory ProjectProfile with persisted DataStore preferences
        viewModelScope.launch {
            preferencesManager.projectProfileFlow.collect { savedProfile ->
                _projectProfile.value = savedProfile
            }
        }

        // Synchronize Home Screensaver & Shared Mini Map preferences with DataStore
        viewModelScope.launch {
            preferencesManager.homeScreensaverSettingsFlow.collect { savedSettings ->
                var resolvedSnapshot: HomeScreensaverSettings? = null
                synchronized(homeScreensaverMutationLock) {
                    if (homeScreensaverFlushedVersion == homeScreensaverWriteVersion) {
                        val currentEpoch = _homeScreensaverSettings.value.recenterEpoch
                        val updated = savedSettings.copy(recenterEpoch = currentEpoch)
                        _homeScreensaverSettings.value = updated
                        resolvedSnapshot = updated
                    }
                }
                resolvedSnapshot?.let { snap ->
                    CtecsNavigationTelemetryHub.updateTelemetry(screensaverSettings = snap)
                }
            }
        }

        // Synchronize Navigation Notification preferences with DataStore & Hub
        viewModelScope.launch {
            preferencesManager.navigationNotificationSettingsFlow.collect { savedNotif ->
                var resolvedNotif: com.example.model.NavigationNotificationSettings? = null
                synchronized(navNotifMutationLock) {
                    if (navNotifFlushedVersion == navNotifWriteVersion) {
                        _navigationNotificationSettings.value = savedNotif
                        resolvedNotif = savedNotif
                    }
                }
                resolvedNotif?.let { snap ->
                    CtecsNavigationTelemetryHub.updateTelemetry(navigationNotificationSettings = snap)
                    syncBackgroundNavigationService()
                }
            }
        }

        // Synchronize Widget settings with DataStore, Hub, and Native AppWidgets
        viewModelScope.launch {
            preferencesManager.widgetSettingsFlow.collect { savedWidgets ->
                var resolvedWidgets: com.example.model.CtecsWidgetSettings? = null
                synchronized(widgetSettingsMutationLock) {
                    if (widgetSettingsFlushedVersion == widgetSettingsWriteVersion) {
                        _widgetSettings.value = savedWidgets
                        resolvedWidgets = savedWidgets
                    }
                }
                resolvedWidgets?.let { snap ->
                    CtecsNavigationTelemetryHub.updateTelemetry(widgetSettings = snap)
                    com.example.widget.CtecsWidgetUpdater.cacheWidgetSettings(getApplication(), snap)
                    com.example.widget.CtecsWidgetUpdater.updateAllWidgets(getApplication())
                }
            }
        }

        // Synchronize KM Stone Arrival Alert settings with DataStore & Hub
        viewModelScope.launch {
            preferencesManager.kmStoneAlertSettingsFlow.collect { savedAlerts ->
                var resolvedAlerts: com.example.model.KmStoneAlertSettings? = null
                synchronized(kmStoneAlertMutationLock) {
                    if (kmStoneAlertFlushedVersion == kmStoneAlertWriteVersion) {
                        _kmStoneAlertSettings.value = savedAlerts
                        resolvedAlerts = savedAlerts
                    }
                }
                resolvedAlerts?.let { snap ->
                    CtecsNavigationTelemetryHub.updateTelemetry(kmStoneAlertSettings = snap)
                    syncBackgroundNavigationService()
                }
            }
        }

        // Synchronize Chainage Alarm settings with DataStore & Hub
        viewModelScope.launch {
            preferencesManager.chainageAlarmSettingsFlow.collect { savedAlarms ->
                var resolvedAlarms: com.example.model.ChainageAlarmSettings? = null
                synchronized(chainageAlarmMutationLock) {
                    if (chainageAlarmFlushedVersion == chainageAlarmWriteVersion) {
                        _chainageAlarmSettings.value = savedAlarms
                        resolvedAlarms = savedAlarms
                    }
                }
                resolvedAlarms?.let { snap ->
                    CtecsNavigationTelemetryHub.updateTelemetry(chainageAlarmSettings = snap)
                    syncBackgroundNavigationService()
                }
            }
        }

        // Initialize central Voice Manager & synchronize Global Voice Settings with DataStore/Hub
        com.example.voice.CtecsVoiceManager.ensureInitialized(
            context = getApplication(),
            initialSettings = _globalVoiceSettings.value
        )
        viewModelScope.launch {
            preferencesManager.globalVoiceSettingsFlow.collect { savedVoice ->
                _globalVoiceSettings.value = savedVoice
                CtecsNavigationTelemetryHub.updateTelemetry(globalVoiceSettings = savedVoice)
            }
        }
        viewModelScope.launch {
            com.example.voice.CtecsVoiceManager.lastErrorEvent.collect { err ->
                if (!err.isNullOrBlank()) {
                    android.util.Log.w("MainViewModel", "Voice engine error: $err")
                }
            }
        }

        // Track active Camera or Survey recording so KM Stone alerts & voice never leak into mic audio
        viewModelScope.launch {
            combine(_isRecording, cameraSettings, surveyManager.activeSession) { isRec, camSettings, surveySession ->
                val isSurveyActive = surveySession != null &&
                    surveySession.status == com.example.survey.model.SurveyStatus.RECORDING
                val micActive = isRec && camSettings.recordAudio
                (isRec || isSurveyActive) to micActive
            }.distinctUntilChanged().collect { (recordingActive, micActive) ->
                CtecsNavigationTelemetryHub.updateTelemetry(
                    isCameraOrSurveyRecording = recordingActive,
                    isMicAudioRecordingActive = micActive
                )
            }
        }

        // Mirror live chainage, route, project, compass, and clock format into shared Navigation Hub
        // and forward synchronized central chainage directly into SurveyManager (zero coroutine lag/race)
        viewModelScope.launch {
            var lastSurveyedPoint: GeoPoint? = null
            var lastSurveyedTimeMs = -1L
            liveMatchResult.collect { match ->
                CtecsNavigationTelemetryHub.updateTelemetry(matchResult = match)
                val loc = locationTracker.locationState.value
                evaluateChainageIntegrityReadOnly(match = match, loc = loc)
                // Incremental live chainage navigation update (zero duplicate GPS listener)
                val currentNavTarget = _activeChainageNavTarget.value
                if (currentNavTarget != null) {
                    val updatedNav = chainageLiveNavigationTracker.update(
                        matchResult = match,
                        gpsPoint = loc.point,
                        gpsAccuracy = loc.accuracy,
                        routeData = activeRouteData.value,
                        calibration = activeKmzCalibration.value
                    )
                    if (updatedNav != null) {
                        _liveChainageNavState.value = updatedNav
                        if (chainageLiveNavigationTracker.consumeArrivalNotification()) {
                            com.example.navigation.ChainageArrivalNotifier.notifyDestinationReached(
                                getApplication(),
                                currentNavTarget
                            )
                        }
                    }
                }
                val pt = loc.point
                if (pt != null && !isGpsLocationUnavailableOrInvalid(loc) && !match.isGpsStaleOrUnavailable) {
                    val sameFix = lastSurveyedTimeMs == loc.lastFixTime &&
                        lastSurveyedPoint?.latitude == pt.latitude &&
                        lastSurveyedPoint?.longitude == pt.longitude
                    if (!sameFix) {
                        lastSurveyedTimeMs = loc.lastFixTime
                        lastSurveyedPoint = pt
                        // SURVEY MODE ISOLATION: Never forward calibrated (CUSTOM_CORRECTION) chainage to SurveyManager.
                        // Forward ONLY raw uncalibrated KMZ chainage when it belongs strictly to the locked route.
                        val lockedSurvey = surveyManager.activeSession.value
                        val routeMatchesLock = lockedSurvey == null ||
                            lockedSurvey.lockedRouteId.isBlank() ||
                            activeRouteData.value?.id == lockedSurvey.lockedRouteId
                        val isTrustedRawCentral = routeMatchesLock &&
                            match.confidence != com.example.model.MatchConfidence.NO_MATCH &&
                            !match.isUncertain &&
                            (match.source == ChainageSource.KMZ || match.source == ChainageSource.CUSTOM_CORRECTION)
                        val rawUncalibratedMm = match.effectiveRawPreciseMillimetres
                            ?.takeIf { isTrustedRawCentral }
                        val rawUncalibratedMetres = rawUncalibratedMm
                            ?.let { Chainage.millimetresToRoundedMetres(it) }
                            ?: match.rawUncorrectedChainage?.metres?.takeIf { isTrustedRawCentral }
                        surveyManager.processLocationUpdate(
                            point = pt,
                            accuracy = loc.accuracy,
                            speedMps = loc.speed ?: 0f,
                            bearing = loc.bearing ?: 0f,
                            centralizedChainageMetres = rawUncalibratedMetres,
                            centralizedPreciseMillimetres = rawUncalibratedMm,
                            timestampMs = loc.lastFixTime,
                            hasBearing = loc.bearing != null,
                            isAlignmentLocked = isTrustedRawCentral
                        )
                    }
                }
            }
        }
        viewModelScope.launch {
            activeRouteData.collect { route ->
                val lockedSurvey = surveyManager.activeSession.value
                if (lockedSurvey != null &&
                    surveyManager.isSurveyProjectLocked() &&
                    lockedSurvey.lockedRouteId.isNotBlank() &&
                    (route == null || route.id != lockedSurvey.lockedRouteId)
                ) {
                    surveyManager.pauseDueToUnavailableProject(
                        "Locked KMZ alignment (${lockedSurvey.lockedKmzFileName.ifBlank { lockedSurvey.lockedRouteId }}) is unavailable. Recording paused — no project switch occurred."
                    )
                }
                lastCalculatedMatchResult = null
                lastActiveCalibrationIdForHysteresis = null
                if (route != null && route.embeddedCalibrations.isNotEmpty()) {
                    ingestEmbeddedCalibrationsFromRoute(route)
                }
                CtecsNavigationTelemetryHub.sharedDirectionManager.onAlignmentChanged(
                    routeId = route?.id,
                    alignmentId = selectedAlignmentId.value ?: route?.selectedAlignmentId ?: route?.activeAlignment?.id
                )
                val refreshedDir = evaluateAndPublishSmartDirection(
                    loc = locationTracker.locationState.value,
                    matchResult = _autoMatchStateFlow.value,
                    route = route
                )
                _autoMatchStateFlow.update { current ->
                    current.copy(
                        detectedSide = refreshedDir.confirmedSide ?: "Unknown",
                        smartDirectionState = refreshedDir
                    )
                }
                syncKmzCalibrationDerivedState(route = route)
                CtecsNavigationTelemetryHub.updateTelemetry(routeData = route)
                syncBackgroundNavigationService()
                com.example.widget.CtecsWidgetUpdater.updateAllWidgets(getApplication())
            }
        }
        // Immediately synchronize persisted manual direction lock (or AUTO) on ViewModel startup
        // so reopening the Camera or recreating Activity restores the exact mode before any GPS fix arrives.
        run {
            val initialDirPrefs = _smartDirectionPreferences.value
            CtecsNavigationTelemetryHub.updateTelemetry(directionPreferences = initialDirPrefs)
            if (initialDirPrefs.controlMode == com.example.model.DirectionControlMode.MANUAL_OVERRIDE &&
                !initialDirPrefs.normalizedManualSide.isNullOrBlank()
            ) {
                val restoredSide = initialDirPrefs.normalizedManualSide!!
                CtecsNavigationTelemetryHub.sharedDirectionManager.onManualDirectionSelected(
                    restoredSide,
                    initialDirPrefs.manualSelectedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
                )
                progressionTracker.setManualSide(restoredSide)
                val restoredEnum = RoadSide.fromString(restoredSide)
                if (_projectProfile.value.roadSide != restoredEnum) {
                    _projectProfile.update { it.copy(roadSide = restoredEnum) }
                }
            } else {
                CtecsNavigationTelemetryHub.sharedDirectionManager.onAutoModeSelected()
                progressionTracker.clearManualSide()
            }
            val initialDirState = evaluateAndPublishSmartDirection(
                loc = locationTracker.locationState.value,
                matchResult = _autoMatchStateFlow.value,
                route = activeRouteData.value
            )
            _autoMatchStateFlow.update { current ->
                current.copy(
                    detectedSide = initialDirState.confirmedSide ?: "Unknown",
                    smartDirectionState = initialDirState
                )
            }
        }

        viewModelScope.launch {
            preferencesManager.smartDirectionPreferencesFlow.collect { prefs ->
                var applied: com.example.model.SmartDirectionPreferences? = null
                synchronized(smartDirectionMutationLock) {
                    if (smartDirectionFlushedVersion == smartDirectionWriteVersion) {
                        _smartDirectionPreferences.value = prefs
                        applied = prefs
                    }
                }
                applied?.let { resolved ->
                    CtecsNavigationTelemetryHub.updateTelemetry(directionPreferences = resolved)
                    if (resolved.controlMode == com.example.model.DirectionControlMode.MANUAL_OVERRIDE &&
                        !resolved.normalizedManualSide.isNullOrBlank()
                    ) {
                        val sideLabel = resolved.normalizedManualSide!!
                        CtecsNavigationTelemetryHub.sharedDirectionManager.onManualDirectionSelected(
                            sideLabel,
                            resolved.manualSelectedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
                        )
                        progressionTracker.setManualSide(sideLabel)
                    } else {
                        CtecsNavigationTelemetryHub.sharedDirectionManager.onAutoModeSelected()
                        progressionTracker.clearManualSide()
                    }
                    manualDirectionInactivityJob?.cancel()
                    manualDirectionInactivityJob = null
                }
            }
        }
        viewModelScope.launch {
            _projectProfile.collect { profile ->
                CtecsNavigationTelemetryHub.updateTelemetry(projectProfile = profile)
                com.example.widget.CtecsWidgetUpdater.updateAllWidgets(getApplication())
            }
        }
        viewModelScope.launch {
            _currentLocationName.collect { locName ->
                CtecsNavigationTelemetryHub.updateTelemetry(locationName = locName)
                com.example.widget.CtecsWidgetUpdater.updateAllWidgets(getApplication())
            }
        }
        viewModelScope.launch {
            compassState.collect { compass ->
                CtecsNavigationTelemetryHub.updateTelemetry(compassState = compass)
            }
        }
        viewModelScope.launch {
            cameraSettings.collect { cam ->
                CtecsNavigationTelemetryHub.updateTelemetry(is24HourFormat = cam.is24HourFormat)
            }
        }

        // Evaluate KM Stone Arrival Alerts, Chainage Alarms & update Home-Screen Widgets on GPS/Chainage changes
        viewModelScope.launch(Dispatchers.Default) {
            combine(
                locationTracker.locationState,
                liveMatchResult,
                activeRouteData,
                _projectProfile,
                combine(_kmStoneAlertSettings, _chainageAlarmSettings) { kmCfg, alarmCfg -> kmCfg to alarmCfg }
            ) { loc, match, route, profile, (alertSettings, chainageAlarmCfg) ->
                if (!CtecsNavigationTelemetryHub.isServiceRunning.value &&
                    !CtecsNavigationTelemetryHub.isKmStoneServiceRunning.value
                ) {
                    val isRec = CtecsNavigationTelemetryHub.isCameraOrSurveyRecording.value
                    val events = CtecsNavigationTelemetryHub.sharedKmStoneDetector.evaluate(
                        locationState = loc,
                        matchResult = match,
                        routeData = route,
                        projectRoadSide = profile.roadSide,
                        settings = alertSettings,
                        smartDirectionState = match.smartDirectionState
                    )
                    if (events.isNotEmpty()) {
                        events.forEach { evt ->
                            _lastKmStoneAlertEvent.value = evt
                            com.example.navigation.KmStoneAlertFeedbackManager.dispatchAlert(
                                context = getApplication(),
                                event = evt,
                                settings = alertSettings,
                                isRecordingActive = isRec
                            )
                        }
                    }

                    val alarmEvents = runCatching {
                        CtecsNavigationTelemetryHub.sharedChainageAlarmEngine.evaluate(
                            locationState = loc,
                            matchResult = match,
                            routeData = route,
                            projectRoadSide = profile.roadSide,
                            settings = chainageAlarmCfg,
                            smartDirectionState = match.smartDirectionState
                        )
                    }.onFailure {
                        android.util.Log.e("MainViewModel", "Chainage alarm evaluation failed", it)
                    }.getOrDefault(emptyList())
                    if (alarmEvents.isNotEmpty()) {
                        alarmEvents.forEach { evt ->
                            val liveItem = _chainageAlarmSettings.value.alarms
                                .firstOrNull { it.id == evt.alarm.id }
                            if (liveItem != null && (!liveItem.isEligibleForMonitoring() || liveItem.isSnoozed(evt.timestampMs))) {
                                return@forEach
                            }
                            runCatching {
                                updateChainageAlarmState { current ->
                                    current.withAlarmMilestoneProgress(
                                        alarmId = evt.alarm.id,
                                        currentChainageMetres = evt.currentChainageMetres,
                                        milestoneMetres = evt.milestoneChainageMetres,
                                        nextMilestoneMetres = evt.nextMilestoneMetres,
                                        isArrival = evt.isArrival,
                                        remainingStageMetres = evt.stageMetres,
                                        nowMs = evt.timestampMs
                                    )
                                }
                                _lastChainageAlarmEvent.value = evt
                                CtecsNavigationTelemetryHub.recordChainageAlarmEvent(evt)
                                com.example.navigation.ChainageAlarmFeedbackManager.dispatchTrigger(
                                    context = getApplication(),
                                    event = evt,
                                    settings = _chainageAlarmSettings.value,
                                    isRecordingActive = isRec
                                )
                            }.onFailure {
                                android.util.Log.e("MainViewModel", "Failed dispatching Chainage Alarm trigger", it)
                            }
                        }
                    }
                }
                Unit
            }.collect {
                com.example.widget.CtecsWidgetUpdater.updateAllWidgets(getApplication())
            }
        }

        // Foreground live GPS & travel-direction voice announcements (skipped when FGS already owns them)
        viewModelScope.launch(Dispatchers.Default) {
            var lastForegroundGpsUsable: Boolean? = null
            var lastForegroundSide: String? = null
            combine(
                locationTracker.locationState,
                liveMatchResult,
                activeRouteData
            ) { loc, match, route ->
                Triple(loc, match, route)
            }.collect { (loc, match, route) ->
                if (CtecsNavigationTelemetryHub.isServiceRunning.value ||
                    CtecsNavigationTelemetryHub.isKmStoneServiceRunning.value ||
                    CtecsNavigationTelemetryHub.isCameraOrSurveyRecording.value ||
                    route == null
                ) {
                    return@collect
                }
                val isUsable = loc.point != null && loc.isUsable
                val prevUsable = lastForegroundGpsUsable
                if (prevUsable != null && prevUsable != isUsable) {
                    com.example.voice.CtecsVoiceManager.announce(
                        context = getApplication(),
                        request = com.example.model.VoiceAnnouncementRequest(
                            text = com.example.model.VoiceAnnouncementFormatter.formatGpsSignalAlert(
                                acquired = isUsable,
                                accuracyMetres = loc.accuracy?.toInt()
                            ),
                            priority = com.example.model.VoicePriority.NAVIGATION,
                            sourceModule = "navigation_gps",
                            dedupKey = "gps_usable_$isUsable",
                            cooldownMs = 15_000L,
                            replaceCategoryKey = "gps_status"
                        )
                    )
                }
                lastForegroundGpsUsable = isUsable

                val side = match.smartDirectionState?.confirmedSide
                    ?.trim()?.uppercase()
                    ?.takeIf { it == "LHS" || it == "RHS" }
                val prevSide = lastForegroundSide
                if (side != null && prevSide != null && prevSide != side) {
                    com.example.voice.CtecsVoiceManager.announce(
                        context = getApplication(),
                        request = com.example.model.VoiceAnnouncementRequest(
                            text = com.example.model.VoiceAnnouncementFormatter.formatDirectionChange(
                                newSide = side,
                                currentChainage = match.chainage?.format()
                            ),
                            priority = com.example.model.VoicePriority.NAVIGATION,
                            sourceModule = "navigation_direction",
                            dedupKey = "nav_side_$side",
                            cooldownMs = 20_000L,
                            replaceCategoryKey = "nav_direction",
                            gpsTimestampMs = loc.lastFixTime
                        )
                    )
                }
                if (side != null) {
                    lastForegroundSide = side
                }
            }
        }

        // Retain last valid GPS coordinate/bearing & feed centralized Map Heading engine seamlessly
        viewModelScope.launch {
            locationTracker.locationState.collect { loc ->
                if (loc.point != null) {
                    _lastValidLocation.value = loc.point
                }
                if (loc.bearing != null) {
                    lastValidGpsBearing = loc.bearing
                }
                mapHeadingManager.processGpsSample(
                    point = loc.point,
                    speedMps = loc.speed,
                    gpsBearingDeg = loc.bearing,
                    accuracyMetres = loc.accuracy.takeIf { it > 0f },
                    routeData = activeRouteData.value,
                    timestampMs = loc.lastFixTime.takeIf { it > 0L } ?: System.currentTimeMillis()
                )
                // Event-driven Home status pill for meaningful GPS tier transitions (no extra polling)
                if (isAppForegrounded && !isPageLoading.value && !homeGlobalRefreshInFlight.get()) {
                    val newTier = when (loc.status) {
                        LocationStatus.READY -> if (loc.point != null) "CONNECTED" else "LOST"
                        LocationStatus.POOR_ACCURACY -> "WEAK"
                        LocationStatus.STALE, LocationStatus.DISABLED, LocationStatus.PERMISSION_DENIED -> "LOST"
                        LocationStatus.IDLE, LocationStatus.ACQUIRING -> lastAnnouncedGpsTier ?: "INITIAL"
                    }
                    val prevTier = lastAnnouncedGpsTier
                    if (prevTier == null) {
                        if (newTier != "INITIAL") lastAnnouncedGpsTier = newTier
                    } else if (newTier != prevTier && newTier != "INITIAL") {
                        val nowMs = System.currentTimeMillis()
                        if ((nowMs - lastGpsStatusToastAtMs) >= 12_000L) {
                            lastAnnouncedGpsTier = newTier
                            lastGpsStatusToastAtMs = nowMs
                            val hasRetainedChainage = liveMatchResult.value.chainage != null
                            when (newTier) {
                                "CONNECTED" -> showStatusToast(
                                    title = "GPS connected",
                                    subtitle = if (hasRetainedChainage) "Chainage updated" else "Signal ready",
                                    type = ToastType.SUCCESS
                                )
                                "WEAK" -> showStatusToast(
                                    title = "GPS weak",
                                    subtitle = if (hasRetainedChainage) "Chainage retained" else "Low accuracy",
                                    type = ToastType.WARNING
                                )
                                "LOST" -> showStatusToast(
                                    title = "GPS signal lost",
                                    subtitle = if (hasRetainedChainage) "Chainage retained" else "Waiting for fix",
                                    type = ToastType.WARNING
                                )
                            }
                        }
                    }
                }
                // Reuse existing single GPS stream to evaluate 10 KM automatic project switching
                evaluateAutoProjectForLocation(loc)
            }
        }

        // Load persisted Auto Project Switching settings
        viewModelScope.launch {
            preferencesManager.autoProjectSwitchingSettingsFlow.collect { settings ->
                _autoProjectSettings.value = settings
            }
        }

        // Shared KMZ/KML offline Mini Map synchronization across all screens
        viewModelScope.launch {
            combine(
                offlineMapAutoPreload,
                offlineMapWifiOnly
            ) { autoPreload, wifiOnly -> autoPreload to wifiOnly }
                .distinctUntilChanged()
                .collect { (autoPreload, wifiOnly) ->
                    offlineMapSyncManager.updatePreferences(
                        context = getApplication(),
                        autoPreload = autoPreload,
                        wifiOnly = wifiOnly
                    )
                }
        }
        viewModelScope.launch {
            combine(
                activeRouteData,
                mapTypePreference,
                _homeScreensaverSettings
            ) { route, mapType, hudSettings ->
                val effectiveType = if (hudSettings.miniMapStyle == MiniMapStyle.SATELLITE ||
                    mapType.equals("satellite", ignoreCase = true)
                ) {
                    "satellite"
                } else {
                    "standard"
                }
                route to effectiveType
            }.distinctUntilChanged().collect { (route, effectiveType) ->
                offlineMapSyncManager.syncRoute(
                    context = getApplication(),
                    routeData = route,
                    mapType = effectiveType
                )
            }
        }

        // Start dedicated conflated GPS + Alignment matching sub-task
        restartCalibrationMatchingSubTask("Initial startup")

        // Synchronize persisted KMZ manual calibrations from DataStore
        viewModelScope.launch {
            preferencesManager.kmzCalibrationsFlow.collect { savedMap ->
                _kmzCalibrationsMap.value = savedMap
                syncKmzCalibrationDerivedState(calibrations = savedMap)
            }
        }
        calibrationMatchingScope.launch {
            effectiveRouteFlow.collect { route ->
                syncKmzCalibrationDerivedState(route = route)
            }
        }

        // Restore saved manual chainage calibration state cleanly on startup / backup restore
        viewModelScope.launch {
            preferencesManager.manualChainageCalibrationFlow.collect { savedCal ->
                synchronized(manualChainageMutationLock) {
                    if (manualChainageFlushedVersion != manualChainageWriteVersion) {
                        return@collect
                    }
                    val latestPersisted = preferencesManager.getInitialManualChainageCalibration()
                    if (savedCal != latestPersisted) {
                        return@collect
                    }
                    val live = _liveManualCalibration.value
                    val sameLiveSession = savedCal.isActive == live.isActive &&
                        savedCal.mode == live.mode &&
                        savedCal.anchorChainageMetres == live.anchorChainageMetres &&
                        savedCal.anchorTimestampMs == live.anchorTimestampMs
                    if (!sameLiveSession) {
                        _liveManualCalibration.value = savedCal
                        _manualCalibrationCommand.value = savedCal
                        lastPersistedManualMetres = savedCal.currentChainageMetres
                        lastPersistedManualCalibrated = savedCal.isDynamicAnchorCalibrated
                        val ch = savedCal.effectiveCurrentMetres?.takeIf { savedCal.isActive }?.let { Chainage(it) }
                        _manualChainage.value = ch
                        _manualChainageText.value = if (savedCal.isActive) {
                            savedCal.effectiveDisplayChainage ?: ch?.format()
                        } else {
                            null
                        }
                    }
                }
            }
        }

        // Initialize and resolve dynamic current location name
        viewModelScope.launch {
            overlayConfig.collect { cfg ->
                if (_currentLocationName.value.isBlank() && cfg.lastDetectedLocationName.isNotBlank()) {
                    _currentLocationName.value = cfg.lastDetectedLocationName
                }
            }
        }

        // Off-route Survey fallback collector ONLY when GPS is active without route chainage match
        // (When liveMatchResult updates on route, it synchronously feeds SurveyManager above)
        viewModelScope.launch {
            var lastOffRouteFixTimeMs = -1L
            locationTracker.locationState.collect { state ->
                val pt = state.point
                if (pt != null && !isGpsLocationUnavailableOrInvalid(state) &&
                    state.lastFixTime != lastOffRouteFixTimeMs &&
                    (activeRouteData.value == null || activeRouteData.value?.markers.isNullOrEmpty() && activeRouteData.value?.alignments.isNullOrEmpty())
                ) {
                    lastOffRouteFixTimeMs = state.lastFixTime
                    surveyManager.processLocationUpdate(
                        point = pt,
                        accuracy = state.accuracy,
                        speedMps = state.speed ?: 0f,
                        bearing = state.bearing ?: 0f,
                        centralizedChainageMetres = null,
                        timestampMs = state.lastFixTime,
                        hasBearing = state.bearing != null,
                        isAlignmentLocked = false
                    )
                }
            }
        }

        // Hydrate cached weather forecast & observation on startup (preserving original observation timestamp)
        weatherRepository.seedFromPersistedForecast(preferencesManager.getInitialCachedWeatherForecastBundle())
        weatherRepository.seedFromPersistedCache(preferencesManager.getInitialCachedWeatherObservation())

        // Isolated, throttled reverse-geocoding & shared live weather collector on Dispatchers.IO
        // Reuses the existing LocationTracker — zero duplicate GPS listeners or network storms
        viewModelScope.launch(Dispatchers.IO) {
            var lastGeocodedPt: com.example.model.GeoPoint? = null
            var lastGeocodedTimeMs = 0L
            var locationGeocodeSeq = 0L
            var activeGeocodeJob: Job? = null
            locationTracker.locationState.collect { state ->
                val pt = state.point ?: return@collect
                val now = System.currentTimeMillis()
                val isGpsValidAndFresh = !isGpsLocationUnavailableOrInvalid(state) &&
                    com.example.location.LocationNameResolver.isValidCoordinate(pt.latitude, pt.longitude)
                if (com.example.location.LocationNameResolver.shouldTriggerLookup(
                        latitude = pt.latitude,
                        longitude = pt.longitude,
                        isGpsValidAndFresh = isGpsValidAndFresh,
                        lastGeocodedLat = lastGeocodedPt?.latitude,
                        lastGeocodedLng = lastGeocodedPt?.longitude,
                        lastAttemptTimeMs = lastGeocodedTimeMs,
                        currentLocationName = _currentLocationName.value,
                        nowMs = now
                    )
                ) {
                    lastGeocodedPt = pt
                    lastGeocodedTimeMs = now
                    val seq = ++locationGeocodeSeq
                    activeGeocodeJob?.cancel()
                    activeGeocodeJob = viewModelScope.launch(Dispatchers.IO) {
                        val name = com.example.location.LocationNameResolver.resolveLocationName(
                            context = getApplication(),
                            latitude = pt.latitude,
                            longitude = pt.longitude
                        )
                        if (seq == locationGeocodeSeq && name.isNotBlank() && name != _currentLocationName.value) {
                            _currentLocationName.value = name
                            preferencesManager.updateLastDetectedLocationName(name)
                            weatherRepository.attachResolvedLocationName(name)
                        }
                    }
                }
                val resolvedName = _currentLocationName.value.ifBlank { overlayConfig.value.lastDetectedLocationName }
                if (resolvedName.isNotBlank()) {
                    weatherRepository.attachResolvedLocationName(resolvedName)
                }
                val ttlMs = weatherIntelligenceSettings.value.autoRefreshIntervalMinutes.toLong() * 60_000L
                val fetchedWeather = weatherRepository.refreshForLocation(
                    point = pt,
                    resolvedLocationName = resolvedName,
                    forceRefresh = false,
                    cacheTtlMs = ttlMs
                )
                if (fetchedWeather != null && fetchedWeather.fetchedAtMs >= now - 2_000L) {
                    val bundle = weatherRepository.forecastBundle.value
                    if (bundle != null) {
                        preferencesManager.saveCachedWeatherForecastBundle(bundle)
                        val alerts = weatherAlertNotifier.evaluateActionableAlerts(
                            bundle = bundle,
                            settings = weatherIntelligenceSettings.value,
                            assessments = highwayWorkAssessments.value
                        )
                        weatherAlertNotifier.dispatchSystemNotifications(getApplication(), alerts)
                    } else {
                        preferencesManager.saveCachedWeatherObservation(fetchedWeather)
                    }
                }
            }
        }

        // Event-driven Location & Chainage Stream Health Watchdog:
        // Zero background timer wakeups when GPS tracking is idle; adapts check interval to active polling rate.
        viewModelScope.launch(Dispatchers.Default) {
            locationTracker.isTrackingFlow.collectLatest { trackingActive ->
                if (!trackingActive) return@collectLatest
                while (true) {
                    val adaptiveDelayMs = maxOf(8_000L, locationTracker.getCurrentPollingIntervalMs() * 2L + 4_000L)
                    kotlinx.coroutines.delay(adaptiveDelayMs)
                    locationTracker.checkAndRecoverIfStale(8_000L)
                }
            }
        }

        // Observe persisted dynamic changelog history and map the currently installed version
        viewModelScope.launch {
            whatsNewManager.releaseHistoryFlow.collect { legacyHistory ->
                val cachedAll = whatsNewManager.getCachedDynamicChangelog().ifEmpty { legacyHistory }
                if (cachedAll.isNotEmpty()) {
                    val channel = com.example.update.AppReleaseChannel.current()
                    val installedVersion = com.example.BuildConfig.VERSION_NAME
                    val visible = com.example.update.WhatsNewManager.filterReleasesForChannelPolicy(
                        entries = cachedAll,
                        channel = channel,
                        installedVersion = installedVersion
                    )
                    val matching = com.example.update.WhatsNewManager.resolveEntryForVersion(
                        entries = cachedAll,
                        installedVersion = installedVersion,
                        channel = channel
                    )
                    _releaseHistory.value = visible.ifEmpty { listOf(matching) }
                    _currentWhatsNewEntry.value = matching
                    _whatsNewFeatures.value = matching.allItems
                    if (_changelogSourceStatus.value == com.example.update.ChangelogSourceStatus.DEFAULT) {
                        _changelogSourceStatus.value = if (visible.isNotEmpty()) {
                            com.example.update.ChangelogSourceStatus.CACHED
                        } else {
                            matching.sourceStatus
                        }
                    }
                }
            }
        }

        // Show What's New once after each update and fetch dynamic changelog automatically
        viewModelScope.launch {
            val shouldShowOnce = whatsNewManager.tryConsumeAutoPopupForVersion()
            if (shouldShowOnce) {
                _showWhatsNewDialog.value = true
                refreshReleaseNotes(forceRefresh = true)
            } else if (whatsNewManager.isHistoryStale()) {
                refreshReleaseNotes(forceRefresh = false)
            }
        }

        // Hydrate update preferences, detect finished upgrades, sync periodic WorkManager checks, and mirror background downloads
        viewModelScope.launch {
            val appCtx = getApplication<Application>()
            val loadedPrefs = com.example.update.UpdatePreferencesStore.load(appCtx)
            if (com.example.update.UpdatePreferencesStore.detectAndRecordAppUpgrade(appCtx, com.example.BuildConfig.VERSION_CODE)) {
                com.example.update.CtecsPackageReplacedReceiver.handlePackageReplaced(appCtx, com.example.BuildConfig.VERSION_CODE)
            } else {
                com.example.update.UpdateWorkScheduler.syncPeriodicCheck(appCtx)
            }
            _updateDownloadHistory.value = com.example.update.UpdatePreferencesStore.loadHistory(appCtx)
            if (loadedPrefs.lastCheckedAtMs > 0L && _updateUiState.value.lastCheckedAtMs == 0L) {
                _updateUiState.update { it.copy(lastCheckedAtMs = loadedPrefs.lastCheckedAtMs) }
            }
            com.example.update.UpdateDownloadBus.snapshot.collect { snap ->
                when (snap.status) {
                    com.example.update.UpdateDownloadStatus.IDLE -> Unit
                    com.example.update.UpdateDownloadStatus.QUEUED,
                    com.example.update.UpdateDownloadStatus.DOWNLOADING -> {
                        if (!_isDownloadingUpdate.value) _isDownloadingUpdate.value = true
                        _updateDownloadProgress.value = snap.progress
                        _updateUiState.update { prev ->
                            prev.copy(
                                status = com.example.update.UpdateStateKind.DOWNLOADING,
                                downloadProgress = snap.progress,
                                downloadedBytes = snap.downloadedBytes,
                                totalBytes = if (snap.totalBytes > 0L) snap.totalBytes else prev.totalBytes,
                                downloadSpeedBytesPerSec = snap.speedBytesPerSec,
                                etaSeconds = snap.etaSeconds,
                                isDownloadPaused = false,
                                apkFileName = snap.apkFileName.ifBlank { prev.apkFileName },
                                statusMessage = if (snap.status == com.example.update.UpdateDownloadStatus.QUEUED) "Queued..." else "Downloading ${snap.releaseTag}...",
                                canRetry = false
                            )
                        }
                    }
                    com.example.update.UpdateDownloadStatus.PAUSED -> {
                        _isDownloadingUpdate.value = false
                        _updateDownloadProgress.value = snap.progress
                        _updateUiState.update { prev ->
                            prev.copy(
                                status = com.example.update.UpdateStateKind.DOWNLOADING,
                                downloadProgress = snap.progress,
                                downloadedBytes = snap.downloadedBytes,
                                totalBytes = if (snap.totalBytes > 0L) snap.totalBytes else prev.totalBytes,
                                downloadSpeedBytesPerSec = 0L,
                                etaSeconds = null,
                                isDownloadPaused = true,
                                apkFileName = snap.apkFileName.ifBlank { prev.apkFileName },
                                statusMessage = "Download paused",
                                detailMessage = "Tap Resume to continue downloading",
                                canRetry = true
                            )
                        }
                    }
                    com.example.update.UpdateDownloadStatus.VERIFYING -> {
                        _isDownloadingUpdate.value = false
                        _updateDownloadProgress.value = 1f
                        _updateUiState.update { prev ->
                            prev.copy(
                                status = com.example.update.UpdateStateKind.DOWNLOAD_COMPLETED,
                                downloadProgress = 1f,
                                isDownloadPaused = false,
                                downloadedApkPath = snap.apkFilePath ?: prev.downloadedApkPath,
                                statusMessage = "Download completed",
                                detailMessage = "Verifying package identity, signature & checksum..."
                            )
                        }
                    }
                    com.example.update.UpdateDownloadStatus.COMPLETED -> {
                        _isDownloadingUpdate.value = false
                        _updateDownloadProgress.value = 1f
                        _updateDownloadHistory.value = com.example.update.UpdatePreferencesStore.loadHistory(appCtx)
                        _updateUiState.update { prev ->
                            prev.copy(
                                status = com.example.update.UpdateStateKind.INSTALLATION_PENDING,
                                downloadProgress = 1f,
                                isDownloadPaused = false,
                                downloadedApkPath = snap.apkFilePath ?: prev.downloadedApkPath,
                                apkFileName = snap.apkFileName.ifBlank { prev.apkFileName },
                                signatureVerified = snap.signatureVerified,
                                sha256Verified = snap.sha256Verified,
                                statusMessage = "Update ready to install",
                                detailMessage = buildString {
                                    append(if (snap.signatureVerified) "Signature verified" else "Package verified")
                                    if (snap.sha256Verified == true) append(" · SHA-256 verified")
                                }
                            )
                        }
                    }
                    com.example.update.UpdateDownloadStatus.CANCELLED -> {
                        _isDownloadingUpdate.value = false
                        _updateDownloadProgress.value = 0f
                        _updateDownloadHistory.value = com.example.update.UpdatePreferencesStore.loadHistory(appCtx)
                        _updateUiState.update { prev ->
                            prev.copy(
                                status = if (prev.availableRelease != null) com.example.update.UpdateStateKind.UPDATE_AVAILABLE else com.example.update.UpdateStateKind.IDLE,
                                downloadProgress = 0f,
                                downloadedBytes = 0L,
                                downloadSpeedBytesPerSec = 0L,
                                etaSeconds = null,
                                isDownloadPaused = false,
                                statusMessage = "Download cancelled",
                                detailMessage = "",
                                canRetry = prev.availableRelease != null
                            )
                        }
                    }
                    com.example.update.UpdateDownloadStatus.FAILED -> {
                        _isDownloadingUpdate.value = false
                        _updateDownloadHistory.value = com.example.update.UpdatePreferencesStore.loadHistory(appCtx)
                        _updateUiState.update { prev ->
                            prev.copy(
                                status = com.example.update.UpdateStateKind.NETWORK_ERROR,
                                isDownloadPaused = false,
                                downloadSpeedBytesPerSec = 0L,
                                etaSeconds = null,
                                statusMessage = "Download failed",
                                detailMessage = snap.errorMessage.orEmpty(),
                                canRetry = snap.canRetry
                            )
                        }
                    }
                    com.example.update.UpdateDownloadStatus.VERIFICATION_FAILED -> {
                        _isDownloadingUpdate.value = false
                        _updateDownloadHistory.value = com.example.update.UpdatePreferencesStore.loadHistory(appCtx)
                        _updateUiState.update { prev ->
                            prev.copy(
                                status = com.example.update.UpdateStateKind.INCOMPATIBLE_UPDATE,
                                isDownloadPaused = false,
                                downloadedApkPath = null,
                                statusMessage = "Update verification failed",
                                detailMessage = snap.errorMessage.orEmpty(),
                                canRetry = false
                            )
                        }
                    }
                }
            }
        }

        // Silent non-blocking startup check for updates (respects user auto-check pref, selected channel & retries)
        viewModelScope.launch {
            kotlinx.coroutines.delay(2_500L)
            val prefs = com.example.update.UpdatePreferencesStore.load(getApplication())
            if (prefs.autoCheckEnabled && appUpdateManager.shouldRunAutomaticCheck()) {
                checkForAppUpdate(isManual = false)
            }
        }

        // Launch-time check: detect if a survey was interrupted and prompt user to resume
        viewModelScope.launch {
            kotlinx.coroutines.delay(450)
            val interrupted = surveyRepository.getInterruptedSessionOnStartup()
            if (interrupted != null) {
                _interruptedSurveySession.value = interrupted
            }
        }

        // Auto-sync storage videos and photos into Room (deferred on IO so first frame stays snappy)
        viewModelScope.launch(Dispatchers.IO) {
            kotlinx.coroutines.delay(1_500L)
            photoRepository.syncMediaFilesFromStorage()
        }

        // Initialize Centralized Project Management (non-destructive migration + active project restoration)
        viewModelScope.launch {
            initializeCentralizedProjects()
        }

        // Seed initial persisted signatures so initial load/recomposition never triggers spurious save animations
        settingsAutoSaveCoordinator.seedPersistedSignature("project_profile", _projectProfile.value.hashCode())
        settingsAutoSaveCoordinator.seedPersistedSignature("camera_settings", cameraSettings.value.hashCode())
        settingsAutoSaveCoordinator.seedPersistedSignature("overlay_config", overlayConfig.value.hashCode())
        settingsAutoSaveCoordinator.seedPersistedSignature("screensaver_settings", _homeScreensaverSettings.value.hashCode())
        settingsAutoSaveCoordinator.seedPersistedSignature("navigation_notifications", _navigationNotificationSettings.value.hashCode())
        settingsAutoSaveCoordinator.seedPersistedSignature("widget_settings", _widgetSettings.value.hashCode())
        settingsAutoSaveCoordinator.seedPersistedSignature("km_stone_alerts", _kmStoneAlertSettings.value.hashCode())
        settingsAutoSaveCoordinator.seedPersistedSignature("chainage_alarms", _chainageAlarmSettings.value.hashCode())
        settingsAutoSaveCoordinator.seedPersistedSignature("offline_auto_preload", offlineMapAutoPreload.value.hashCode())
        settingsAutoSaveCoordinator.seedPersistedSignature("offline_wifi_only", offlineMapWifiOnly.value.hashCode())
        settingsAutoSaveCoordinator.seedPersistedSignature("map_theme", mapThemePreference.value.lowercase().hashCode())
        settingsAutoSaveCoordinator.seedPersistedSignature("map_type", mapTypePreference.value.lowercase().hashCode())

        // Execute genuine weighted startup initialisation ONCE per process/ViewModel lifecycle
        startupInitializationController.startIfNeeded(
            listOf(
                com.example.ui.loader.StartupTask(
                    id = "preferences",
                    statusLabel = "Loading preferences...",
                    weight = 0.25f,
                    isEssential = true
                ) {
                    preferencesManager.getInitialPreferences()
                },
                com.example.ui.loader.StartupTask(
                    id = "database",
                    statusLabel = "Initialising CTECS...",
                    weight = 0.25f,
                    isEssential = true
                ) {
                    db.openHelper.readableDatabase
                },
                com.example.ui.loader.StartupTask(
                    id = "configuration",
                    statusLabel = "Restoring application...",
                    weight = 0.25f,
                    isEssential = true
                ) {
                    _projectProfile.value
                    overlayConfig.value
                    cameraSettings.value
                },
                com.example.ui.loader.StartupTask(
                    id = "services",
                    statusLabel = "Preparing services...",
                    weight = 0.25f,
                    isEssential = true
                ) {
                    CtecsNavigationTelemetryHub.updateTelemetry(
                        projectProfile = _projectProfile.value,
                        screensaverSettings = _homeScreensaverSettings.value,
                        navigationNotificationSettings = _navigationNotificationSettings.value,
                        widgetSettings = _widgetSettings.value,
                        kmStoneAlertSettings = _kmStoneAlertSettings.value,
                        chainageAlarmSettings = _chainageAlarmSettings.value
                    )
                }
            )
        )
    }

    fun setUpdateChannel(channel: com.example.update.AppReleaseChannel) {
        // Strict Stable isolation: Stable builds are permanently locked to Stable and never switch to Beta
        if (appUpdateManager.isStableBuild()) {
            return
        }
        if (_selectedUpdateChannel.value == channel && _updateUiState.value.status != com.example.update.UpdateStateKind.IDLE) {
            return
        }
        appUpdateManager.setSelectedUpdateChannel(channel)
        appUpdateManager.clearAcknowledgedUpdateVersion()
        _selectedUpdateChannel.value = channel
        _availableUpdate.value = null
        _updateUiState.value = com.example.update.UpdateUiState(
            status = com.example.update.UpdateStateKind.IDLE,
            selectedChannel = channel,
            installedVersionName = com.example.BuildConfig.VERSION_NAME,
            installedVersionCode = com.example.BuildConfig.VERSION_CODE,
            lastKnownValidRelease = appUpdateManager.getLastKnownValidRelease(channel)
        )
        refreshReleaseNotes(forceRefresh = true)
        checkForAppUpdate(isManual = true, forceBypassCache = true)
    }

    fun onUpdateSectionOpened() {
        if (_isCheckingUpdate.value || _isDownloadingUpdate.value) return
        val currentState = _updateUiState.value
        val now = System.currentTimeMillis()
        val needsFreshCheck = currentState.status == com.example.update.UpdateStateKind.IDLE ||
            currentState.status == com.example.update.UpdateStateKind.NETWORK_ERROR ||
            currentState.status == com.example.update.UpdateStateKind.APK_UNAVAILABLE ||
            currentState.status == com.example.update.UpdateStateKind.RATE_LIMITED ||
            !currentState.lastCheckSucceeded ||
            (now - lastUpdateSectionAutoCheckMs) >= 120_000L
        if (needsFreshCheck) {
            lastUpdateSectionAutoCheckMs = now
            checkForAppUpdate(isManual = false, forceBypassCache = !currentState.lastCheckSucceeded)
        }
    }

    fun openAvailableUpdateDialog() {
        val candidate = _updateUiState.value.availableRelease
            ?: _updateUiState.value.lastKnownValidRelease?.takeIf { it.isUpdateAvailable }
            ?: return
        if (appUpdateManager.isStableBuild() && (candidate.isBeta || candidate.isPrerelease)) {
            return
        }
        _availableUpdate.value = candidate
    }

    fun checkForAppUpdate(isManual: Boolean = false, forceBypassCache: Boolean = false) {
        if (updateCheckJob?.isActive == true && !forceBypassCache) {
            return
        }
        val isStableBuild = appUpdateManager.isStableBuild()
        val currentChannel = if (isStableBuild) {
            com.example.update.AppReleaseChannel.STABLE
        } else {
            _selectedUpdateChannel.value
        }
        updateCheckJob = viewModelScope.launch {
            _isCheckingUpdate.value = true
            _updateUiState.update { prev ->
                prev.copy(
                    status = com.example.update.UpdateStateKind.CHECKING,
                    selectedChannel = currentChannel,
                    installedVersionName = com.example.BuildConfig.VERSION_NAME,
                    installedVersionCode = com.example.BuildConfig.VERSION_CODE,
                    statusMessage = if (isStableBuild) "Checking for updates..." else "Checking ${currentChannel.label} updates...",
                    detailMessage = "",
                    canRetry = false
                )
            }

            val outcome = appUpdateManager.checkForUpdateDetailed(
                targetChannel = currentChannel,
                isManual = isManual,
                forceBypassCache = forceBypassCache || isManual
            )
            _isCheckingUpdate.value = false
            val checkedAtMs = System.currentTimeMillis()
            com.example.update.UpdatePreferencesStore.recordLastCheckTimestamp(getApplication(), checkedAtMs)

            when (outcome) {
                is com.example.update.UpdateCheckOutcome.UpdateAvailable -> {
                    // Defensive Stable isolation guard: never display or notify any prerelease on Stable builds
                    if (isStableBuild && (outcome.release.isBeta || outcome.release.isPrerelease)) {
                        return@launch
                    }
                    unregisterUpdateNetworkRecoveryCallback()
                    val changelogSync = whatsNewManager.syncDynamicChangelog(
                        forceRefresh = true,
                        channel = currentChannel,
                        installedVersion = com.example.BuildConfig.VERSION_NAME
                    )
                    _releaseHistory.value = changelogSync.visibleReleases
                    _currentWhatsNewEntry.value = changelogSync.currentVersionEntry
                    _whatsNewFeatures.value = changelogSync.currentVersionEntry.allItems
                    _changelogSourceStatus.value = changelogSync.sourceStatus

                    val enrichedInfo = com.example.update.AppUpdateManager.enrichReleaseInfoWithChangelog(
                        releaseInfo = outcome.release,
                        changelogEntries = changelogSync.allReleases,
                        sourceStatus = changelogSync.sourceStatus
                    )

                    _updateUiState.update { prev ->
                        prev.copy(
                            status = com.example.update.UpdateStateKind.UPDATE_AVAILABLE,
                            selectedChannel = currentChannel,
                            availableRelease = enrichedInfo,
                            lastKnownValidRelease = enrichedInfo,
                            statusMessage = if (isStableBuild) "Update Available" else "${currentChannel.label} Update Available",
                            detailMessage = "${enrichedInfo.tagName} is ready to download",
                            lastCheckedAtMs = checkedAtMs,
                            lastCheckSucceeded = true,
                            rateLimitResetAtMs = null,
                            canRetry = false,
                            isFromCache = outcome.fromCache,
                            diagnostics = outcome.diagnostics
                        )
                    }

                    if (isManual) {
                        appUpdateManager.clearAcknowledgedUpdateVersion()
                    }
                    if (isManual || !appUpdateManager.isUpdateVersionAcknowledged(enrichedInfo.tagName)) {
                        _availableUpdate.value = enrichedInfo
                    }
                    if (!isManual) {
                        val prefs = com.example.update.UpdatePreferencesStore.load(getApplication())
                        com.example.update.UpdateNotificationManager.showUpdateAvailableNotification(
                            context = getApplication(),
                            release = enrichedInfo,
                            forceManual = false
                        )
                        if (prefs.autoDownloadEnabled &&
                            !enrichedInfo.apkDownloadUrl.isNullOrBlank() &&
                            !_isDownloadingUpdate.value
                        ) {
                            com.example.update.UpdateWorkScheduler.enqueueBackgroundDownload(
                                context = getApplication(),
                                release = enrichedInfo,
                                forceReplace = false
                            )
                        }
                    }
                }

                is com.example.update.UpdateCheckOutcome.UpToDate -> {
                    unregisterUpdateNetworkRecoveryCallback()
                    val latest = outcome.latestCheckedRelease?.takeUnless {
                        isStableBuild && (it.isBeta || it.isPrerelease)
                    }
                    if (latest != null &&
                        !latest.isBeta &&
                        latest.tagName.isNotBlank() &&
                        (latest.publishedAt.isNotBlank() || latest.apkDownloadUrl != null)
                    ) {
                        whatsNewManager.recordStableReleaseInfo(latest)
                    }
                    _availableUpdate.value = null
                    _updateUiState.update { prev ->
                        prev.copy(
                            status = com.example.update.UpdateStateKind.UP_TO_DATE,
                            selectedChannel = currentChannel,
                            availableRelease = null,
                            lastKnownValidRelease = latest ?: prev.lastKnownValidRelease?.takeUnless {
                                isStableBuild && (it.isBeta || it.isPrerelease)
                            },
                            statusMessage = if (isStableBuild) "You're using the latest version." else "You're using the latest available version.",
                            detailMessage = if (isStableBuild) {
                                "v${com.example.BuildConfig.VERSION_NAME} (Build ${com.example.BuildConfig.VERSION_CODE})"
                            } else {
                                "${currentChannel.label} v${com.example.BuildConfig.VERSION_NAME} (Build ${com.example.BuildConfig.VERSION_CODE})"
                            },
                            lastCheckedAtMs = checkedAtMs,
                            lastCheckSucceeded = true,
                            rateLimitResetAtMs = null,
                            canRetry = false,
                            isFromCache = outcome.fromCache,
                            diagnostics = outcome.diagnostics
                        )
                    }
                    if (isManual) {
                        val msg = if (isStableBuild) {
                            "You're using the latest version."
                        } else {
                            "You're using the latest available version."
                        }
                        _uiMessages.emit(UiMessage.Info(msg))
                        showToast(msg, ToastType.SUCCESS)
                    }
                }

                is com.example.update.UpdateCheckOutcome.ApkUnavailable -> {
                    _availableUpdate.value = null
                    _updateUiState.update { prev ->
                        prev.copy(
                            status = com.example.update.UpdateStateKind.APK_UNAVAILABLE,
                            selectedChannel = currentChannel,
                            availableRelease = outcome.release,
                            statusMessage = "Release found — APK unavailable",
                            detailMessage = outcome.message,
                            lastCheckedAtMs = checkedAtMs,
                            lastCheckSucceeded = false,
                            canRetry = true,
                            isFromCache = false,
                            diagnostics = outcome.diagnostics
                        )
                    }
                    if (isManual) {
                        _uiMessages.emit(UiMessage.Info(outcome.message))
                        showToast(outcome.message, ToastType.WARNING)
                    }
                }

                is com.example.update.UpdateCheckOutcome.IncompatibleUpdate -> {
                    _availableUpdate.value = null
                    _updateUiState.update { prev ->
                        prev.copy(
                            status = com.example.update.UpdateStateKind.INCOMPATIBLE_UPDATE,
                            selectedChannel = currentChannel,
                            availableRelease = outcome.release,
                            statusMessage = "Incompatible update",
                            detailMessage = outcome.reason,
                            lastCheckedAtMs = checkedAtMs,
                            lastCheckSucceeded = false,
                            canRetry = false,
                            isFromCache = false,
                            diagnostics = outcome.diagnostics
                        )
                    }
                    if (isManual) {
                        _uiMessages.emit(UiMessage.Error(outcome.reason))
                        showToast(outcome.reason, ToastType.ERROR)
                    }
                }

                is com.example.update.UpdateCheckOutcome.RateLimited -> {
                    val safeLastKnown = (outcome.lastKnownValidRelease ?: _updateUiState.value.lastKnownValidRelease)
                        ?.takeUnless { isStableBuild && (it.isBeta || it.isPrerelease) }
                    _updateUiState.update { prev ->
                        prev.copy(
                            status = com.example.update.UpdateStateKind.RATE_LIMITED,
                            selectedChannel = currentChannel,
                            lastKnownValidRelease = safeLastKnown,
                            statusMessage = "Update service busy",
                            detailMessage = outcome.message,
                            lastCheckedAtMs = checkedAtMs,
                            lastCheckSucceeded = false,
                            rateLimitResetAtMs = outcome.resetAtMs,
                            canRetry = true,
                            isFromCache = false,
                            diagnostics = outcome.diagnostics
                        )
                    }
                    if (isManual) {
                        _uiMessages.emit(UiMessage.Error(outcome.message))
                        showToast(outcome.message, ToastType.WARNING)
                    }
                }

                is com.example.update.UpdateCheckOutcome.NetworkError -> {
                    registerUpdateNetworkRecoveryCallback()
                    val safeLastKnown = (outcome.lastKnownValidRelease ?: _updateUiState.value.lastKnownValidRelease)
                        ?.takeUnless { isStableBuild && (it.isBeta || it.isPrerelease) }
                    val cleanMsg = outcome.message.ifBlank { "Unable to check for updates." }
                    _updateUiState.update { prev ->
                        prev.copy(
                            status = com.example.update.UpdateStateKind.NETWORK_ERROR,
                            selectedChannel = currentChannel,
                            lastKnownValidRelease = safeLastKnown,
                            statusMessage = "Unable to check for updates",
                            detailMessage = cleanMsg,
                            lastCheckedAtMs = checkedAtMs,
                            lastCheckSucceeded = false,
                            canRetry = true,
                            isFromCache = false,
                            diagnostics = outcome.diagnostics
                        )
                    }
                    if (isManual) {
                        _uiMessages.emit(UiMessage.Error(cleanMsg))
                        showToast(cleanMsg, ToastType.ERROR)
                    }
                }
            }
        }
    }

    private fun registerUpdateNetworkRecoveryCallback() {
        if (updateNetworkCallback != null) return
        try {
            val cm = getApplication<Application>().getSystemService(android.content.Context.CONNECTIVITY_SERVICE)
                as? android.net.ConnectivityManager ?: return
            val callback = object : android.net.ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: android.net.Network) {
                    val st = _updateUiState.value.status
                    if (st == com.example.update.UpdateStateKind.NETWORK_ERROR && !_isCheckingUpdate.value) {
                        unregisterUpdateNetworkRecoveryCallback()
                        checkForAppUpdate(isManual = false, forceBypassCache = true)
                    }
                }
            }
            cm.registerDefaultNetworkCallback(callback)
            updateNetworkCallback = callback
        } catch (_: Throwable) {
            // Safe no-op on restricted/test environments without ConnectivityManager callbacks
        }
    }

    private fun unregisterUpdateNetworkRecoveryCallback() {
        val cb = updateNetworkCallback ?: return
        updateNetworkCallback = null
        try {
            val cm = getApplication<Application>().getSystemService(android.content.Context.CONNECTIVITY_SERVICE)
                as? android.net.ConnectivityManager ?: return
            cm.unregisterNetworkCallback(cb)
        } catch (_: Throwable) {}
    }

    fun refreshReleaseNotes(forceRefresh: Boolean = true) {
        if (_isLoadingReleaseNotes.value && !forceRefresh) return
        val effectiveChannel = if (appUpdateManager.isStableBuild()) {
            com.example.update.AppReleaseChannel.STABLE
        } else {
            _selectedUpdateChannel.value
        }
        viewModelScope.launch {
            _isLoadingReleaseNotes.value = true
            _releaseNotesError.value = null
            val syncResult = whatsNewManager.syncDynamicChangelog(
                forceRefresh = forceRefresh,
                channel = effectiveChannel,
                installedVersion = com.example.BuildConfig.VERSION_NAME
            )
            _isLoadingReleaseNotes.value = false
            _releaseHistory.value = syncResult.visibleReleases
            _currentWhatsNewEntry.value = syncResult.currentVersionEntry
            _whatsNewFeatures.value = syncResult.currentVersionEntry.allItems
            _changelogSourceStatus.value = syncResult.sourceStatus
            _releaseNotesError.value = null
        }
    }

    fun downloadAndInstallUpdate() {
        if (_isDownloadingUpdate.value) return
        val info = _availableUpdate.value
            ?: _updateUiState.value.availableRelease
            ?: _updateUiState.value.lastKnownValidRelease?.takeIf { it.isUpdateAvailable }
            ?: return
        if (appUpdateManager.isStableBuild() && (info.isBeta || info.isPrerelease)) {
            return
        }
        val url = info.apkDownloadUrl
        if (url.isNullOrBlank()) {
            _updateUiState.update {
                it.copy(
                    status = com.example.update.UpdateStateKind.APK_UNAVAILABLE,
                    statusMessage = "APK unavailable",
                    detailMessage = "No compatible APK asset is available for ${info.tagName}. Tap Retry.",
                    canRetry = true
                )
            }
            return
        }

        val appCtx = getApplication<Application>()
        val fileName = info.apkFileName.ifBlank { "Ctecs-${info.tagName}.apk" }
        com.example.update.UpdateDownloadBus.resetControlFlags()
        updateDownloadJob?.cancel()
        updateDownloadJob = viewModelScope.launch {
            _isDownloadingUpdate.value = true
            _updateDownloadProgress.value = _updateUiState.value.downloadProgress.takeIf { _updateUiState.value.isDownloadPaused } ?: 0f
            _updateUiState.update {
                it.copy(
                    status = com.example.update.UpdateStateKind.DOWNLOADING,
                    availableRelease = info,
                    apkFileName = fileName,
                    totalBytes = info.apkSize,
                    isDownloadPaused = false,
                    statusMessage = "Downloading ${info.tagName}...",
                    detailMessage = "",
                    canRetry = false
                )
            }

            val prefs = com.example.update.UpdatePreferencesStore.load(appCtx)
            var lastNotifAtMs = 0L
            val result = appUpdateManager.downloadApkResumable(
                downloadUrl = url,
                targetFileName = fileName,
                expectedSizeBytes = info.apkSize,
                maxRetries = 2,
                shouldPause = { com.example.update.UpdateDownloadBus.isPauseRequested() },
                shouldCancel = { com.example.update.UpdateDownloadBus.isCancelRequested() },
                onRefreshDownloadUrl = {
                    when (
                        val fresh = appUpdateManager.checkForUpdateDetailed(
                            targetChannel = if (appUpdateManager.isStableBuild()) {
                                com.example.update.AppReleaseChannel.STABLE
                            } else {
                                _selectedUpdateChannel.value
                            },
                            isManual = true,
                            forceBypassCache = true
                        )
                    ) {
                        is com.example.update.UpdateCheckOutcome.UpdateAvailable -> fresh.release.apkDownloadUrl
                        else -> null
                    }
                }
            ) { progress ->
                _updateDownloadProgress.value = progress.progress
                _updateUiState.update {
                    it.copy(
                        downloadProgress = progress.progress,
                        downloadedBytes = progress.downloadedBytes,
                        totalBytes = if (progress.totalBytes > 0L) progress.totalBytes else info.apkSize,
                        downloadSpeedBytesPerSec = progress.speedBytesPerSec,
                        etaSeconds = progress.etaSeconds,
                        isDownloadPaused = false,
                        apkFileName = fileName
                    )
                }
                if (prefs.backgroundNotificationsEnabled) {
                    val now = System.currentTimeMillis()
                    if (now - lastNotifAtMs >= 600L || progress.progress >= 1f) {
                        lastNotifAtMs = now
                        com.example.update.UpdateNotificationManager.showDownloadProgressNotification(
                            context = appCtx,
                            releaseTag = info.tagName,
                            channel = info.channel,
                            apkFileName = fileName,
                            progress = progress,
                            apkUrl = url,
                            apkSize = info.apkSize,
                            versionName = info.versionName,
                            remoteVersionCode = info.remoteVersionCode ?: -1,
                            expectedSha256 = info.expectedSha256.orEmpty(),
                            sha256AssetUrl = info.sha256AssetUrl.orEmpty()
                        )
                    }
                }
            }
            _isDownloadingUpdate.value = false

            if (result.isSuccess) {
                val apkFile = result.getOrNull()
                if (apkFile != null) {
                    _updateUiState.update {
                        it.copy(
                            status = com.example.update.UpdateStateKind.DOWNLOAD_COMPLETED,
                            downloadProgress = 1f,
                            downloadedBytes = apkFile.length(),
                            totalBytes = apkFile.length(),
                            downloadSpeedBytesPerSec = 0L,
                            etaSeconds = null,
                            isDownloadPaused = false,
                            downloadedApkPath = apkFile.absolutePath,
                            apkFileName = apkFile.name,
                            statusMessage = "Download completed",
                            detailMessage = "Verifying package identity, signature & checksum..."
                        )
                    }

                    val expectedSha = withContext(Dispatchers.IO) {
                        appUpdateManager.fetchExpectedSha256IfAvailable(info)
                    }
                    val validation = withContext(Dispatchers.IO) {
                        appUpdateManager.validateDownloadedApk(
                            apkFile = apkFile,
                            expectedApkSize = info.apkSize,
                            expectedVersionCode = info.remoteVersionCode,
                            expectedVersionName = info.versionName,
                            expectedSha256 = expectedSha
                        )
                    }
                    if (!validation.isCompatible) {
                        runCatching { apkFile.delete() }
                        val reason = validation.errorReason ?: "Downloaded APK is incompatible with installed CTECS app."
                        com.example.update.UpdatePreferencesStore.appendHistory(
                            appCtx,
                            com.example.update.UpdateDownloadHistoryEntry(
                                id = "${info.tagName}_${System.currentTimeMillis()}",
                                versionName = info.versionName,
                                tagName = info.tagName,
                                channel = info.channel,
                                apkFileName = apkFile.name,
                                sizeBytes = info.apkSize,
                                status = com.example.update.UpdateDownloadStatus.VERIFICATION_FAILED,
                                timestampMs = System.currentTimeMillis(),
                                signatureVerified = validation.signatureVerified,
                                sha256Verified = validation.sha256Verified,
                                errorMessage = reason
                            )
                        )
                        _updateDownloadHistory.value = com.example.update.UpdatePreferencesStore.loadHistory(appCtx)
                        _availableUpdate.value = null
                        if (validation.isDowngradeOrSameVersion) {
                            appUpdateManager.markReleaseTagIncompatible(info.tagName)
                            appUpdateManager.invalidateReleaseCache("downloaded_apk_older_or_same_version")
                            val latestMsg = if (appUpdateManager.isStableBuild()) {
                                "You're using the latest version."
                            } else {
                                "You're using the latest available version."
                            }
                            com.example.update.UpdateNotificationManager.cancelNotification(
                                appCtx,
                                com.example.update.UpdateNotificationManager.NOTIFICATION_ID_DOWNLOAD
                            )
                            _updateUiState.update {
                                it.copy(
                                    status = com.example.update.UpdateStateKind.UP_TO_DATE,
                                    availableRelease = null,
                                    lastKnownValidRelease = null,
                                    downloadedApkPath = null,
                                    statusMessage = latestMsg,
                                    detailMessage = "",
                                    lastCheckSucceeded = true,
                                    canRetry = false
                                )
                            }
                            _uiMessages.emit(UiMessage.Info(latestMsg))
                            showToast(latestMsg, ToastType.INFO)
                        } else {
                            if (prefs.backgroundNotificationsEnabled) {
                                com.example.update.UpdateNotificationManager.showUpdateFailedNotification(
                                    context = appCtx,
                                    releaseTag = info.tagName,
                                    channel = info.channel,
                                    reason = reason,
                                    canRetry = false
                                )
                            }
                            _updateUiState.update {
                                it.copy(
                                    status = com.example.update.UpdateStateKind.INCOMPATIBLE_UPDATE,
                                    downloadedApkPath = null,
                                    signatureVerified = validation.signatureVerified,
                                    sha256Verified = validation.sha256Verified,
                                    statusMessage = "Update verification failed",
                                    detailMessage = reason,
                                    canRetry = false
                                )
                            }
                            _uiMessages.emit(UiMessage.Error(reason))
                            showToast(reason, ToastType.ERROR)
                        }
                        return@launch
                    }

                    com.example.update.UpdatePreferencesStore.appendHistory(
                        appCtx,
                        com.example.update.UpdateDownloadHistoryEntry(
                            id = "${info.tagName}_${System.currentTimeMillis()}",
                            versionName = info.versionName,
                            tagName = info.tagName,
                            channel = info.channel,
                            apkFileName = apkFile.name,
                            sizeBytes = apkFile.length(),
                            status = com.example.update.UpdateDownloadStatus.COMPLETED,
                            timestampMs = System.currentTimeMillis(),
                            signatureVerified = validation.signatureVerified,
                            sha256Verified = validation.sha256Verified
                        )
                    )
                    _updateDownloadHistory.value = com.example.update.UpdatePreferencesStore.loadHistory(appCtx)
                    _updateUiState.update {
                        it.copy(
                            signatureVerified = validation.signatureVerified,
                            sha256Verified = validation.sha256Verified
                        )
                    }
                    if (prefs.backgroundNotificationsEnabled) {
                        com.example.update.UpdateNotificationManager.showUpdateReadyToInstallNotification(
                            context = appCtx,
                            releaseTag = info.tagName,
                            channel = info.channel,
                            apkFile = apkFile,
                            signatureVerified = validation.signatureVerified,
                            sha256Verified = validation.sha256Verified
                        )
                    } else {
                        com.example.update.UpdateNotificationManager.cancelNotification(
                            appCtx,
                            com.example.update.UpdateNotificationManager.NOTIFICATION_ID_DOWNLOAD
                        )
                    }

                    if (!info.isBeta) {
                        whatsNewManager.recordStableReleaseInfo(info)
                    }
                    appUpdateManager.clearAcknowledgedUpdateVersion()
                    launchValidatedApkInstaller(apkFile, info)
                }
            } else {
                val ex = result.exceptionOrNull()
                when (ex) {
                    is com.example.update.AppUpdateManager.DownloadPausedException -> {
                        val pct = if (info.apkSize > 0L) (ex.downloadedBytes.toFloat() / info.apkSize.toFloat()).coerceIn(0f, 1f) else _updateDownloadProgress.value
                        _updateDownloadProgress.value = pct
                        _updateUiState.update {
                            it.copy(
                                status = com.example.update.UpdateStateKind.DOWNLOADING,
                                availableRelease = info,
                                downloadProgress = pct,
                                downloadedBytes = ex.downloadedBytes,
                                totalBytes = info.apkSize,
                                downloadSpeedBytesPerSec = 0L,
                                etaSeconds = null,
                                isDownloadPaused = true,
                                apkFileName = fileName,
                                statusMessage = "Download paused",
                                detailMessage = "Tap Resume to continue from ${com.example.update.UpdateFormatUtils.formatBytes(ex.downloadedBytes)}",
                                canRetry = true
                            )
                        }
                        if (prefs.backgroundNotificationsEnabled) {
                            com.example.update.UpdateNotificationManager.showDownloadProgressNotification(
                                context = appCtx,
                                releaseTag = info.tagName,
                                channel = info.channel,
                                apkFileName = fileName,
                                progress = com.example.update.UpdateDownloadProgress(
                                    downloadedBytes = ex.downloadedBytes,
                                    totalBytes = info.apkSize,
                                    progress = pct
                                ),
                                isPaused = true,
                                apkUrl = url,
                                apkSize = info.apkSize,
                                versionName = info.versionName,
                                remoteVersionCode = info.remoteVersionCode ?: -1,
                                expectedSha256 = info.expectedSha256.orEmpty(),
                                sha256AssetUrl = info.sha256AssetUrl.orEmpty()
                            )
                        }
                    }
                    is com.example.update.AppUpdateManager.DownloadCancelledException -> {
                        _updateDownloadProgress.value = 0f
                        com.example.update.UpdateNotificationManager.cancelNotification(
                            appCtx,
                            com.example.update.UpdateNotificationManager.NOTIFICATION_ID_DOWNLOAD
                        )
                        com.example.update.UpdatePreferencesStore.appendHistory(
                            appCtx,
                            com.example.update.UpdateDownloadHistoryEntry(
                                id = "${info.tagName}_${System.currentTimeMillis()}",
                                versionName = info.versionName,
                                tagName = info.tagName,
                                channel = info.channel,
                                apkFileName = fileName,
                                sizeBytes = info.apkSize,
                                status = com.example.update.UpdateDownloadStatus.CANCELLED,
                                timestampMs = System.currentTimeMillis()
                            )
                        )
                        _updateDownloadHistory.value = com.example.update.UpdatePreferencesStore.loadHistory(appCtx)
                        _updateUiState.update {
                            it.copy(
                                status = com.example.update.UpdateStateKind.UPDATE_AVAILABLE,
                                availableRelease = info,
                                downloadProgress = 0f,
                                downloadedBytes = 0L,
                                downloadSpeedBytesPerSec = 0L,
                                etaSeconds = null,
                                isDownloadPaused = false,
                                statusMessage = "Download cancelled",
                                detailMessage = "",
                                canRetry = true
                            )
                        }
                    }
                    else -> {
                        val rawErr = ex?.message.orEmpty()
                        val err = if (rawErr.isBlank() ||
                            rawErr.contains("github", ignoreCase = true) ||
                            rawErr.contains("githubusercontent", ignoreCase = true) ||
                            rawErr.contains("reddy7322", ignoreCase = true)
                        ) {
                            "Unable to download update. Please check your connection and try again."
                        } else {
                            rawErr
                        }
                        com.example.update.UpdatePreferencesStore.appendHistory(
                            appCtx,
                            com.example.update.UpdateDownloadHistoryEntry(
                                id = "${info.tagName}_${System.currentTimeMillis()}",
                                versionName = info.versionName,
                                tagName = info.tagName,
                                channel = info.channel,
                                apkFileName = fileName,
                                sizeBytes = info.apkSize,
                                status = com.example.update.UpdateDownloadStatus.FAILED,
                                timestampMs = System.currentTimeMillis(),
                                errorMessage = err
                            )
                        )
                        _updateDownloadHistory.value = com.example.update.UpdatePreferencesStore.loadHistory(appCtx)
                        if (prefs.backgroundNotificationsEnabled) {
                            com.example.update.UpdateNotificationManager.showUpdateFailedNotification(
                                context = appCtx,
                                releaseTag = info.tagName,
                                channel = info.channel,
                                reason = err,
                                canRetry = ex !is com.example.update.AppUpdateManager.InsufficientStorageException,
                                apkUrl = url,
                                apkFileName = fileName,
                                apkSize = info.apkSize,
                                versionName = info.versionName,
                                remoteVersionCode = info.remoteVersionCode ?: -1,
                                expectedSha256 = info.expectedSha256.orEmpty(),
                                sha256AssetUrl = info.sha256AssetUrl.orEmpty()
                            )
                        }
                        _updateUiState.update {
                            it.copy(
                                status = com.example.update.UpdateStateKind.NETWORK_ERROR,
                                availableRelease = info,
                                isDownloadPaused = false,
                                downloadSpeedBytesPerSec = 0L,
                                etaSeconds = null,
                                statusMessage = "Download failed",
                                detailMessage = err,
                                canRetry = ex !is com.example.update.AppUpdateManager.InsufficientStorageException
                            )
                        }
                        _uiMessages.emit(UiMessage.Error(err))
                        showToast(err, ToastType.ERROR)
                    }
                }
            }
        }
    }

    fun pauseUpdateDownload() {
        com.example.update.UpdateDownloadBus.requestPause()
    }

    fun resumeUpdateDownload() {
        if (!_isDownloadingUpdate.value) {
            downloadAndInstallUpdate()
        }
    }

    fun cancelUpdateDownload() {
        com.example.update.UpdateDownloadBus.requestCancel()
        com.example.update.UpdateWorkScheduler.cancelActiveDownloadWork(getApplication())
        val fileName = _updateUiState.value.apkFileName.ifBlank {
            _updateUiState.value.availableRelease?.apkFileName.orEmpty()
        }
        if (fileName.isNotBlank()) {
            runCatching { appUpdateManager.getPartialApkFile(fileName).delete() }
        }
        com.example.update.UpdateNotificationManager.cancelNotification(
            getApplication(),
            com.example.update.UpdateNotificationManager.NOTIFICATION_ID_DOWNLOAD
        )
        if (!_isDownloadingUpdate.value) {
            _updateDownloadProgress.value = 0f
            _updateUiState.update { prev ->
                prev.copy(
                    status = if (prev.availableRelease != null) com.example.update.UpdateStateKind.UPDATE_AVAILABLE else com.example.update.UpdateStateKind.IDLE,
                    downloadProgress = 0f,
                    downloadedBytes = 0L,
                    downloadSpeedBytesPerSec = 0L,
                    etaSeconds = null,
                    isDownloadPaused = false,
                    statusMessage = "Download cancelled",
                    detailMessage = ""
                )
            }
        }
    }

    fun setUpdateAutoCheckEnabled(enabled: Boolean) {
        val ctx = getApplication<Application>()
        com.example.update.UpdatePreferencesStore.update(ctx) { it.copy(autoCheckEnabled = enabled) }
        com.example.update.UpdateWorkScheduler.syncPeriodicCheck(ctx)
    }

    fun setUpdateAutoDownloadEnabled(enabled: Boolean) {
        com.example.update.UpdatePreferencesStore.update(getApplication()) { it.copy(autoDownloadEnabled = enabled) }
    }

    fun setUpdateWifiOnlyDownload(enabled: Boolean) {
        com.example.update.UpdatePreferencesStore.update(getApplication()) {
            it.copy(
                wifiOnlyDownload = enabled,
                allowMobileDataDownload = if (enabled) false else it.allowMobileDataDownload
            )
        }
    }

    fun setUpdateAllowMobileDataDownload(enabled: Boolean) {
        com.example.update.UpdatePreferencesStore.update(getApplication()) {
            it.copy(
                allowMobileDataDownload = enabled,
                wifiOnlyDownload = if (enabled) false else true
            )
        }
    }

    fun setUpdateBackgroundNotificationsEnabled(enabled: Boolean) {
        com.example.update.UpdatePreferencesStore.update(getApplication()) {
            it.copy(backgroundNotificationsEnabled = enabled)
        }
    }

    fun refreshUpdateDownloadHistory() {
        _updateDownloadHistory.value = com.example.update.UpdatePreferencesStore.loadHistory(getApplication())
    }

    fun clearUpdateDownloadHistory() {
        com.example.update.UpdatePreferencesStore.clearHistory(getApplication())
        _updateDownloadHistory.value = emptyList()
    }

    fun installDownloadedApkIfReady() {
        val path = _updateUiState.value.downloadedApkPath ?: return
        val apkFile = java.io.File(path)
        val info = _updateUiState.value.availableRelease ?: _availableUpdate.value
        if (!apkFile.exists()) {
            downloadAndInstallUpdate()
            return
        }
        viewModelScope.launch {
            val expectedSha = if (info != null) {
                withContext(Dispatchers.IO) { appUpdateManager.fetchExpectedSha256IfAvailable(info) }
            } else null
            val validation = withContext(Dispatchers.IO) {
                appUpdateManager.validateDownloadedApk(
                    apkFile = apkFile,
                    expectedApkSize = info?.apkSize ?: 0L,
                    expectedVersionCode = info?.remoteVersionCode,
                    expectedVersionName = info?.versionName,
                    expectedSha256 = expectedSha
                )
            }
            if (!validation.isCompatible) {
                runCatching { apkFile.delete() }
                val reason = validation.errorReason ?: "Downloaded APK is incompatible."
                _updateUiState.update {
                    it.copy(
                        status = com.example.update.UpdateStateKind.INCOMPATIBLE_UPDATE,
                        downloadedApkPath = null,
                        statusMessage = "Incompatible update blocked",
                        detailMessage = reason
                    )
                }
                _uiMessages.emit(UiMessage.Error(reason))
                return@launch
            }
            launchValidatedApkInstaller(apkFile, info)
        }
    }

    private suspend fun launchValidatedApkInstaller(
        apkFile: java.io.File,
        info: com.example.update.AppReleaseInfo?
    ) {
        when (appUpdateManager.installApk(apkFile)) {
            com.example.update.InstallLaunchResult.LAUNCHED_INSTALLER -> {
                _availableUpdate.value = null
                _updateUiState.update {
                    it.copy(
                        status = com.example.update.UpdateStateKind.INSTALLATION_PENDING,
                        availableRelease = info ?: it.availableRelease,
                        downloadedApkPath = apkFile.absolutePath,
                        statusMessage = "Installation pending",
                        detailMessage = "Confirm update in Android package installer"
                    )
                }
                _uiMessages.emit(UiMessage.Success("Update verified. Confirm installation to proceed."))
            }
            com.example.update.InstallLaunchResult.REQUIRES_UNKNOWN_SOURCES_PERMISSION -> {
                _updateUiState.update {
                    it.copy(
                        status = com.example.update.UpdateStateKind.INSTALLATION_PENDING,
                        availableRelease = info ?: it.availableRelease,
                        downloadedApkPath = apkFile.absolutePath,
                        statusMessage = "Installation permission required",
                        detailMessage = "Allow CTECS to install updates, then tap Install APK"
                    )
                }
                _uiMessages.emit(UiMessage.Info("Enable 'Install unknown apps' for CTECS, then tap Install APK."))
            }
            com.example.update.InstallLaunchResult.FILE_MISSING,
            com.example.update.InstallLaunchResult.LAUNCH_FAILED -> {
                _updateUiState.update {
                    it.copy(
                        status = com.example.update.UpdateStateKind.NETWORK_ERROR,
                        statusMessage = "Installer could not start",
                        detailMessage = "Tap Retry to download and install again.",
                        canRetry = true
                    )
                }
                _uiMessages.emit(UiMessage.Error("Could not launch Android installer. Please retry."))
            }
        }
    }

    fun dismissUpdateDialog() {
        _availableUpdate.value?.let { current ->
            appUpdateManager.acknowledgeUpdateVersion(current.tagName.ifBlank { current.versionName })
        }
        _availableUpdate.value = null
    }

    fun openWhatsNew() {
        _showWhatsNewDialog.value = true
        refreshReleaseNotes(forceRefresh = true)
    }

    fun dismissWhatsNew() {
        viewModelScope.launch {
            whatsNewManager.markCurrentVersionAsSeen()
            _showWhatsNewDialog.value = false
        }
    }

    private var isCompassToolOverlayOpen: Boolean = false

    fun setCompassToolActive(active: Boolean) {
        if (isCompassToolOverlayOpen == active) return
        isCompassToolOverlayOpen = active
        if (isAppForegrounded && !_isScreensaverScreenOff.value && !_isScreensaverAodActive.value) {
            if (shouldRunCompassForCurrentTab()) {
                compassTracker.startTracking()
            } else {
                compassTracker.stopTracking()
            }
        }
    }

    private fun shouldRunCompassForCurrentTab(tab: AppTab = _currentTab.value): Boolean {
        return tab == AppTab.HOME ||
            tab == AppTab.CAMERA ||
            tab == AppTab.ROUTES ||
            tab == AppTab.SURVEY ||
            tab == AppTab.WEATHER ||
            (tab == AppTab.HIGHWAY_TOOLS && isCompassToolOverlayOpen)
    }

    fun setTab(tab: AppTab) {
        _currentTab.value = tab
        locationTracker.setHighFrequencyMode(tab == AppTab.CAMERA || tab == AppTab.SURVEY)
        if (isAppForegrounded && !_isScreensaverScreenOff.value && !_isScreensaverAodActive.value) {
            if (shouldRunCompassForCurrentTab(tab)) {
                compassTracker.startTracking()
            } else {
                // Conserve accelerometer/magnetometer battery on non-sensor screens (Settings, Gallery, Notes, Tools)
                compassTracker.stopTracking()
            }
        }
    }

    fun setFlashMode(mode: com.example.model.CameraFlashMode) {
        _flashMode.value = mode
        _isFlashOn.value = mode != com.example.model.CameraFlashMode.OFF
        preferencesManager.launchSafeEdit {
            preferencesManager.updateFlashMode(mode)
        }
    }

    fun toggleFlash() {
        val nextMode = if (_flashMode.value == com.example.model.CameraFlashMode.OFF) {
            com.example.model.CameraFlashMode.ON
        } else {
            com.example.model.CameraFlashMode.OFF
        }
        setFlashMode(nextMode)
    }

    fun toggleCameraFacing() {
        val next = !_isFrontCamera.value
        _isFrontCamera.value = next
        preferencesManager.launchSafeEdit {
            preferencesManager.updateIsFrontCamera(next)
        }
    }

    fun openManualChainageDialog() {
        _showManualChainageDialog.value = true
    }

    fun closeManualChainageDialog() {
        _showManualChainageDialog.value = false
    }

    fun setManualChainage(
        input: String,
        mode: com.example.model.ManualChainageMode = _liveManualCalibration.value.mode,
        closeDialog: Boolean = true
    ) {
        val trimmed = input.trim()
        if (trimmed.isBlank()) {
            clearManualChainage()
            return
        }
        val parsedMm = Chainage.parseMillimetres(trimmed)
        if (parsedMm == null) {
            viewModelScope.launch {
                _uiMessages.emit(UiMessage.Error("Invalid chainage format. Use e.g. 174+250, 198+880, or 200000"))
                showToast("Invalid chainage format (e.g. 174+250 or 198+880)", ToastType.ERROR)
            }
            return
        }
        val parsed = Chainage.fromMillimetres(parsedMm)
        val formatted = Chainage.formatStandardFromMillimetres(parsedMm)
        val nowMs = System.currentTimeMillis()
        val newCal = progressionTracker.establishManualCalibration(
            enteredChainage = parsed,
            mode = mode,
            currentAutoResult = _autoMatchStateFlow.value,
            locationState = locationTracker.locationState.value,
            routeId = activeRouteData.value?.id,
            nowMs = nowMs,
            enteredMillimetres = parsedMm
        )
        val writeVersion: Long
        synchronized(manualChainageMutationLock) {
            manualChainageWriteVersion += 1L
            writeVersion = manualChainageWriteVersion
            _manualChainage.value = parsed
            _manualChainageText.value = formatted
            _liveManualCalibration.value = newCal
            _manualCalibrationCommand.value = newCal
            lastPersistedManualMetres = newCal.currentChainageMetres
            lastPersistedManualCalibrated = newCal.isDynamicAnchorCalibrated
        }
        if (closeDialog) {
            _showManualChainageDialog.value = false
        }
        val modeDetail = if (mode == com.example.model.ManualChainageMode.DYNAMIC_CORRECTION) {
            val off = newCal.formattedOffsetBadge
            if (newCal.isDynamicAnchorCalibrated && off != null) {
                "Dynamic calibrated ($off)"
            } else {
                "Dynamic mode (awaiting reliable GPS)"
            }
        } else {
            "Continue Stable Chainage"
        }
        preferencesManager.launchSafeEdit {
            try {
                preferencesManager.updateManualChainageCalibration(newCal)
            } finally {
                synchronized(manualChainageMutationLock) {
                    if (writeVersion > manualChainageFlushedVersion) {
                        manualChainageFlushedVersion = writeVersion
                    }
                }
            }
        }
        viewModelScope.launch {
            val currentList = savedCustomChainages.value.toMutableList()
            if (currentList.none { it.equals(formatted, ignoreCase = true) }) {
                currentList.add(0, formatted)
                preferencesManager.saveCustomChainagesList(currentList)
            }
            _uiMessages.emit(UiMessage.Success("Manual chainage ($modeDetail): $formatted"))
            showToast("$formatted • ${mode.shortLabel}", ToastType.SUCCESS)
        }
    }

    /**
     * Switches cleanly between [com.example.model.ManualChainageMode.CONTINUE_STABLE] and
     * [com.example.model.ManualChainageMode.DYNAMIC_CORRECTION] while strictly preserving
     * the current displayed chainage without unexpected jumps.
     */
    fun setManualChainageMode(targetMode: com.example.model.ManualChainageMode) {
        val currentLive = _liveManualCalibration.value
        val nowMs = System.currentTimeMillis()
        if (!currentLive.isActive) {
            val updatedInactive = currentLive.copy(mode = targetMode, lastUpdatedTimestampMs = nowMs)
            val writeVersion: Long
            synchronized(manualChainageMutationLock) {
                manualChainageWriteVersion += 1L
                writeVersion = manualChainageWriteVersion
                _liveManualCalibration.value = updatedInactive
                _manualCalibrationCommand.value = updatedInactive
            }
            preferencesManager.launchSafeEdit {
                try {
                    preferencesManager.updateManualChainageCalibration(updatedInactive)
                } finally {
                    synchronized(manualChainageMutationLock) {
                        if (writeVersion > manualChainageFlushedVersion) {
                            manualChainageFlushedVersion = writeVersion
                        }
                    }
                }
            }
            return
        }
        if (currentLive.mode == targetMode) return

        val switched = progressionTracker.switchManualMode(
            currentCalibration = currentLive,
            targetMode = targetMode,
            currentAutoResult = _autoMatchStateFlow.value,
            locationState = locationTracker.locationState.value,
            routeId = activeRouteData.value?.id,
            nowMs = nowMs
        )
        val writeVersion: Long
        synchronized(manualChainageMutationLock) {
            manualChainageWriteVersion += 1L
            writeVersion = manualChainageWriteVersion
            _liveManualCalibration.value = switched
            _manualCalibrationCommand.value = switched
            val switchedMm = switched.effectiveCurrentMillimetres
            if (switchedMm != null) {
                _manualChainage.value = Chainage.fromMillimetres(switchedMm)
                _manualChainageText.value = Chainage.formatStandardFromMillimetres(switchedMm)
            }
            lastPersistedManualMetres = switched.currentChainageMetres
            lastPersistedManualCalibrated = switched.isDynamicAnchorCalibrated
        }
        preferencesManager.launchSafeEdit {
            try {
                preferencesManager.updateManualChainageCalibration(switched)
            } finally {
                synchronized(manualChainageMutationLock) {
                    if (writeVersion > manualChainageFlushedVersion) {
                        manualChainageFlushedVersion = writeVersion
                    }
                }
            }
        }
        val msg = if (targetMode == com.example.model.ManualChainageMode.DYNAMIC_CORRECTION) {
            val off = switched.formattedOffsetBadge
            if (switched.isDynamicAnchorCalibrated && off != null) {
                "Dynamic Correction active ($off)"
            } else {
                "Dynamic Correction active (waiting GPS lock)"
            }
        } else {
            "Continue Stable Chainage active"
        }
        showToast(msg, ToastType.INFO)
    }

    /**
     * Explicit user-controlled recalibration at current GPS position (preserves active mode or uses target mode).
     */
    fun recalibrateManualChainage(
        input: String? = null,
        mode: com.example.model.ManualChainageMode = _liveManualCalibration.value.mode
    ) {
        val effectiveInput = input?.trim()?.takeIf { it.isNotBlank() }
            ?: _liveManualCalibration.value.effectiveDisplayChainage
            ?: liveMatchResult.value.chainage?.format()
            ?: return
        setManualChainage(input = effectiveInput, mode = mode, closeDialog = false)
    }

    fun clearManualChainage() {
        val cleared: com.example.model.ManualChainageCalibrationState
        val writeVersion: Long
        synchronized(manualChainageMutationLock) {
            val preservedMode = _liveManualCalibration.value.mode
            cleared = com.example.model.ManualChainageCalibrationState.inactive(preservedMode)
            manualChainageWriteVersion += 1L
            writeVersion = manualChainageWriteVersion
            _manualChainage.value = null
            _manualChainageText.value = null
            _liveManualCalibration.value = cleared
            _manualCalibrationCommand.value = cleared
            lastPersistedManualMetres = null
            lastPersistedManualCalibrated = false
        }
        progressionTracker.resetManualProgressionSession()
        _showManualChainageDialog.value = false
        preferencesManager.launchSafeEdit {
            try {
                preferencesManager.updateManualChainageCalibration(cleared)
            } finally {
                synchronized(manualChainageMutationLock) {
                    if (writeVersion > manualChainageFlushedVersion) {
                        manualChainageFlushedVersion = writeVersion
                    }
                }
            }
        }
        viewModelScope.launch {
            _uiMessages.emit(UiMessage.Info("Reset to automatic chainage"))
            showToast("Reset to automatic chainage", ToastType.INFO)
        }
    }

    fun addCustomChainagePreset(input: String) {
        val parsed = Chainage.parse(input.trim()) ?: return
        val displayStr = parsed.format()
        viewModelScope.launch {
            val currentList = savedCustomChainages.value.toMutableList()
            currentList.removeAll { it.equals(displayStr, ignoreCase = true) }
            currentList.add(0, displayStr)
            preferencesManager.saveCustomChainagesList(currentList)
            showToast("Saved chainage preset: $displayStr", ToastType.SUCCESS)
        }
    }

    fun updateCustomChainagePreset(oldValue: String, newValue: String) {
        val parsed = Chainage.parse(newValue.trim()) ?: return
        val displayStr = parsed.format()
        viewModelScope.launch {
            val currentList = savedCustomChainages.value.toMutableList()
            val idx = currentList.indexOfFirst { it.equals(oldValue, ignoreCase = true) }
            if (idx >= 0) {
                currentList[idx] = displayStr
            } else {
                currentList.add(0, displayStr)
            }
            preferencesManager.saveCustomChainagesList(currentList)
            if (_manualChainageText.value.equals(oldValue, ignoreCase = true)) {
                setManualChainage(displayStr, _liveManualCalibration.value.mode, closeDialog = false)
            }
            showToast("Updated chainage: $displayStr", ToastType.SUCCESS)
        }
    }

    fun deleteCustomChainagePreset(value: String) {
        viewModelScope.launch {
            val currentList = savedCustomChainages.value.filterNot { it.equals(value, ignoreCase = true) }
            preferencesManager.saveCustomChainagesList(currentList)
        }
    }

    sealed class KmzCalibrationApplyResult {
        data class Success(
            val calibration: KmzManualCalibration,
            val referenceChainage: String,
            val correctedChainage: String,
            val offsetText: String,
            val alignmentName: String,
            val title: String = "✓ Chainage Calibration Applied Successfully",
            val details: String
        ) : KmzCalibrationApplyResult()

        data class Failure(
            val reason: String
        ) : KmzCalibrationApplyResult()
    }

    /**
     * Validates, durably saves, and applies a KMZ/KML manual chainage calibration in one operation,
     * returning a real [KmzCalibrationApplyResult] so the Calibration popup only closes and shows
     * success feedback AFTER persistence and live chainage refresh succeed.
     */
    suspend fun applyManualKmzCalibrationAndAwait(
        manualReferenceInput: String,
        originalKmzMetresOverride: Long? = null,
        gpsPointOverride: GeoPoint? = null,
        alignmentIdOverride: String? = null,
        calibrationCodeOverride: String? = null,
        startChainageMetresOverride: Long? = null,
        endChainageMetresOverride: Long? = null,
        laneOrDirectionOverride: String? = null,
        verificationStatus: com.example.model.CalibrationVerificationStatus = com.example.model.CalibrationVerificationStatus.VERIFIED,
        isManuallyAdjusted: Boolean = false,
        manuallyAdjustedFields: Set<String> = emptySet(),
        appendToProjectKmlKmz: Boolean = false
    ): KmzCalibrationApplyResult {
        val baseRoute = activeRouteData.value
            ?: return KmzCalibrationApplyResult.Failure(
                "Import or select a KMZ/KML alignment before calibrating."
            )

        val (parsedManualRefMm, parseErr) =
            KmzCalibrationEngine.parseManualReferenceChainageMillimetres(manualReferenceInput)
        if (parsedManualRefMm == null || parseErr != null) {
            return KmzCalibrationApplyResult.Failure(
                parseErr ?: "Invalid verified reference chainage. Enter a value like 144+800."
            )
        }
        val parsedManualRef = Chainage.fromMillimetres(parsedManualRefMm)

        val normalizedStartOverride = if (startChainageMetresOverride != null && endChainageMetresOverride != null) {
            minOf(startChainageMetresOverride, endChainageMetresOverride)
        } else {
            startChainageMetresOverride
        }
        val normalizedEndOverride = if (startChainageMetresOverride != null && endChainageMetresOverride != null) {
            maxOf(startChainageMetresOverride, endChainageMetresOverride)
        } else {
            endChainageMetresOverride
        }

        if (normalizedStartOverride != null && normalizedStartOverride > parsedManualRef.metres) {
            return KmzCalibrationApplyResult.Failure(
                "Start chainage must be less than or equal to reference chainage."
            )
        }
        if (normalizedEndOverride != null && normalizedEndOverride < parsedManualRef.metres) {
            return KmzCalibrationApplyResult.Failure(
                "End chainage must be greater than or equal to reference chainage."
            )
        }

        if (!alignmentIdOverride.isNullOrBlank() &&
            baseRoute.alignments.isNotEmpty() &&
            baseRoute.alignments.none { it.id == alignmentIdOverride }
        ) {
            return KmzCalibrationApplyResult.Failure(
                "Selected KMZ alignment could not be found in '${baseRoute.name}'. Please reselect an alignment."
            )
        }

        val currentAuto = _autoMatchStateFlow.value
        val effectiveAlignId = alignmentIdOverride?.takeIf { it.isNotBlank() }
            ?: selectedAlignmentId.value?.takeIf { it.isNotBlank() }
            ?: currentAuto.matchedAlignmentId.takeIf { it.isNotBlank() }
            ?: baseRoute.selectedAlignmentId
        val effectiveRoute = if (!effectiveAlignId.isNullOrBlank()) {
            baseRoute.copy(selectedAlignmentId = effectiveAlignId)
        } else {
            baseRoute
        }
        val targetAlignment = KmzCalibrationEngine.resolveEffectiveAlignment(
            routeData = effectiveRoute,
            alignmentId = effectiveAlignId,
            alignmentName = currentAuto.matchedAlignmentName.takeIf { it.isNotBlank() }
        )
        if (targetAlignment == null && baseRoute.alignments.isEmpty() && baseRoute.markers.isEmpty()) {
            return KmzCalibrationApplyResult.Failure(
                "Calibration cannot be applied because the selected KMZ alignment has no geometry."
            )
        }

        val effectiveGpsPt = gpsPointOverride ?: locationTracker.locationState.value.point
        val resolvedFromGps = if (originalKmzMetresOverride == null && effectiveGpsPt != null && targetAlignment != null) {
            KmzCalibrationEngine.resolveAlignmentPositionFromGps(
                routeData = effectiveRoute,
                alignment = targetAlignment,
                gpsPoint = effectiveGpsPt
            )
        } else null

        val resolvedOriginalKmzMm: Long? = originalKmzMetresOverride?.times(Chainage.MILLIMETRES_PER_METRE)
            ?: currentAuto.effectiveRawPreciseMillimetres?.takeIf {
                currentAuto.confidence != com.example.model.MatchConfidence.NO_MATCH
            }
            ?: currentAuto.rawUncorrectedChainage?.totalMillimetres?.takeIf {
                currentAuto.confidence != com.example.model.MatchConfidence.NO_MATCH
            }
            ?: currentAuto.effectivePreciseMillimetres?.takeIf {
                currentAuto.confidence != com.example.model.MatchConfidence.NO_MATCH &&
                    (currentAuto.source == ChainageSource.KMZ || currentAuto.source == ChainageSource.CUSTOM_CORRECTION)
            }
            ?: resolvedFromGps?.originalKmzMillimetres

        if (resolvedOriginalKmzMm == null) {
            return KmzCalibrationApplyResult.Failure(
                "Waiting for valid GPS location on the KMZ/KML alignment."
            )
        }
        val resolvedOriginalKmzMetres = Chainage.millimetresToRoundedMetres(resolvedOriginalKmzMm)

        val resolvedPos = KmzCalibrationEngine.resolveAlignmentPositionForOriginalChainageMillimetres(
            routeData = effectiveRoute,
            originalKmzMillimetres = resolvedOriginalKmzMm,
            targetAlignment = targetAlignment
        )
        val liveMatchedAnchorDist: Double? = when {
            currentAuto.confidence != com.example.model.MatchConfidence.NO_MATCH &&
                currentAuto.distanceAlongAlignmentMetres.isFinite() &&
                (targetAlignment == null || currentAuto.matchedAlignmentId.isBlank() ||
                    currentAuto.matchedAlignmentId == targetAlignment.id) &&
                ((currentAuto.effectiveRawPreciseMillimetres ?: currentAuto.rawUncorrectedChainage?.totalMillimetres)?.let {
                    kotlin.math.abs(it - resolvedOriginalKmzMm) <= 5_000L
                } == true) -> currentAuto.distanceAlongAlignmentMetres
            resolvedFromGps != null &&
                resolvedFromGps.distanceAlongAlignmentMetres.isFinite() &&
                kotlin.math.abs(resolvedFromGps.originalKmzMillimetres - resolvedOriginalKmzMm) <= 5_000L ->
                resolvedFromGps.distanceAlongAlignmentMetres
            else -> null
        }
        val effectiveAnchorDistanceAlongMetres = liveMatchedAnchorDist ?: resolvedPos.distanceAlongAlignmentMetres

        val currentLoc = locationTracker.locationState.value
        val effectiveGpsAccuracy = currentLoc.accuracy.takeIf { it > 0f && it.isFinite() } ?: 3.5f
        val effectiveSignedLateral = resolvedFromGps?.parallelOffset?.signedLateralOffsetMetres
            ?: currentAuto.signedLateralOffsetMetres
        val effectiveOffsetZone = resolvedFromGps?.parallelOffset?.zone
            ?: currentAuto.centerlineOffsetZone.takeIf {
                currentAuto.confidence != com.example.model.MatchConfidence.NO_MATCH
            }
            ?: com.example.model.KmzManualCalibration.resolveZoneFromSignedOffset(effectiveSignedLateral)

        val resolvedAlignId = targetAlignment?.id?.takeIf { it.isNotBlank() } ?: effectiveRoute.id
        val routeExisting = KmzCalibrationEngine.listCalibrationsForRoute(_kmzCalibrationsMap.value, effectiveRoute.id)

        // Duplicate-reference prevention: reject identical reference at same anchor unless boundaries/code changed
        if (startChainageMetresOverride == null && endChainageMetresOverride == null &&
            KmzCalibrationEngine.isDuplicateCalibration(
                calibrations = _kmzCalibrationsMap.value,
                routeId = effectiveRoute.id,
                alignmentId = resolvedAlignId,
                originalKmzMetres = resolvedOriginalKmzMetres,
                manualReferenceMetres = parsedManualRef.metres
            )
        ) {
            return KmzCalibrationApplyResult.Failure(
                "Duplicate calibration reference (${Chainage.formatStandardFromMillimetres(parsedManualRefMm)} at ${Chainage.formatStandardFromMillimetres(resolvedOriginalKmzMm)}) already exists."
            )
        }

        val existingAtSameAnchor = _kmzCalibrationsMap.value.entries.firstOrNull { (_, existing) ->
            val exAlign = existing.alignmentId.ifBlank { existing.routeId }
            existing.routeId == effectiveRoute.id &&
                exAlign == resolvedAlignId &&
                kotlin.math.abs(existing.originalKmzMetres - resolvedOriginalKmzMetres) <=
                KmzCalibrationEngine.SAME_ANCHOR_MERGE_PROXIMITY_METRES
        }

        val calibration = try {
            if (existingAtSameAnchor != null) {
                KmzCalibrationEngine.editCalibration(
                    existing = existingAtSameAnchor.value,
                    routeData = effectiveRoute,
                    alignment = targetAlignment,
                    newManualReferenceMetres = parsedManualRef.metres,
                    newOriginalKmzMetres = resolvedOriginalKmzMetres,
                    newGpsPoint = effectiveGpsPt ?: resolvedPos.point,
                    newGpsAccuracyMetres = effectiveGpsAccuracy,
                    newSignedLateralOffsetMetres = effectiveSignedLateral,
                    newCalibrationCode = calibrationCodeOverride,
                    newStartChainageMetres = startChainageMetresOverride,
                    newEndChainageMetres = endChainageMetresOverride,
                    newLaneOrDirection = laneOrDirectionOverride,
                    newVerificationStatus = verificationStatus,
                    isManuallyAdjusted = isManuallyAdjusted,
                    manuallyAdjustedFields = manuallyAdjustedFields,
                    appendedToKmlKmz = if (appendToProjectKmlKmz) true else null,
                    newManualReferenceMillimetres = parsedManualRefMm,
                    newOriginalKmzMillimetres = resolvedOriginalKmzMm
                )
            } else {
                KmzCalibrationEngine.createCalibration(
                    routeData = effectiveRoute,
                    alignment = targetAlignment,
                    originalKmzMetres = resolvedOriginalKmzMetres,
                    manualReferenceMetres = parsedManualRef.metres,
                    anchorDistanceAlongMetres = effectiveAnchorDistanceAlongMetres,
                    anchorPoint = effectiveGpsPt ?: resolvedPos.point,
                    gpsAccuracyMetres = effectiveGpsAccuracy,
                    signedLateralOffsetMetres = effectiveSignedLateral,
                    centerlineOffsetZone = effectiveOffsetZone,
                    calibrationCode = calibrationCodeOverride,
                    projectId = resolveActiveProjectIdForCalibration().orEmpty(),
                    highwayId = _projectProfile.value.highwayId,
                    laneOrDirection = laneOrDirectionOverride.orEmpty(),
                    startChainageMetresOverride = startChainageMetresOverride,
                    endChainageMetresOverride = endChainageMetresOverride,
                    verificationStatus = verificationStatus,
                    isManuallyAdjusted = isManuallyAdjusted,
                    manuallyAdjustedFields = manuallyAdjustedFields,
                    appendedToKmlKmz = appendToProjectKmlKmz,
                    existingCalibrations = routeExisting,
                    originalKmzMillimetresOverride = resolvedOriginalKmzMm,
                    manualReferenceMillimetresOverride = parsedManualRefMm
                )
            }
        } catch (t: Throwable) {
            return KmzCalibrationApplyResult.Failure(
                t.message?.takeIf { it.isNotBlank() } ?: "Unable to build calibration for the selected alignment."
            )
        }

        val recordKey = KmzCalibrationEngine.recordStorageKey(calibration)
        val updatedMap = _kmzCalibrationsMap.value.toMutableMap().apply {
            existingAtSameAnchor?.key?.let { remove(it) }
            remove(KmzCalibrationEngine.storageKey(calibration.routeId, calibration.alignmentId))
            put(recordKey, calibration)
        }.toMap()

        // Persist durably BEFORE mutating active in-memory state or reporting success
        try {
            preferencesManager.executeSafeEdit {
                preferencesManager.saveAllKmzCalibrations(updatedMap)
            }
        } catch (t: Throwable) {
            return KmzCalibrationApplyResult.Failure(
                "Failed to save calibration: ${t.message?.takeIf { it.isNotBlank() } ?: "storage error"}. Please try again."
            )
        }

        _kmzCalibrationsMap.value = updatedMap
        syncActiveProjectCalibrations(updatedMap)

        // Reset only auto smoothing buffer so the calibrated offset applies immediately without touching manual LHS/RHS lock
        progressionTracker.resetAutoChainageFilterOnly()
        ChainageMatcher.resetJumpValidationState()
        lastCalculatedMatchResult = null

        val locForEval = if (currentLoc.point != null) {
            currentLoc
        } else if (effectiveGpsPt != null) {
            currentLoc.copy(
                point = effectiveGpsPt,
                accuracy = effectiveGpsAccuracy,
                status = LocationStatus.READY,
                lastFixTime = currentLoc.lastFixTime.takeIf { it > 0L } ?: System.currentTimeMillis()
            )
        } else {
            currentLoc
        }

        val seq = nextAlignmentMatchSequence()
        val refreshedMatch = computeAutoMatchForState(
            loc = locForEval,
            route = effectiveRoute,
            calibrations = updatedMap
        )
        commitAutoMatchIfLatest(
            sequence = seq,
            result = refreshedMatch,
            route = effectiveRoute,
            calibrations = updatedMap
        )
        val broadcastMatch = if (refreshedMatch.chainage != null) refreshedMatch else liveMatchResult.value
        CtecsNavigationTelemetryHub.updateTelemetry(matchResult = broadcastMatch)

        if (appendToProjectKmlKmz) {
            appendCalibrationsToActiveKmlKmz()
        }

        val refFormatted = calibration.formattedManualReference
        val correctedFormatted = refreshedMatch.chainage?.format()
            ?: liveMatchResult.value.chainage?.format()
            ?: refFormatted
        val offsetFormatted = calibration.formattedOffset
        val alignDisplay = targetAlignment?.name?.takeIf { it.isNotBlank() }
            ?: calibration.alignmentName.takeIf { it.isNotBlank() }
            ?: effectiveRoute.name
        val details = buildString {
            append("Reference: ").append(refFormatted)
            append(" • Corrected: ").append(correctedFormatted)
            append(" • Offset: ").append(offsetFormatted)
            if (alignDisplay.isNotBlank()) {
                append(" • ").append(alignDisplay)
            }
        }

        return KmzCalibrationApplyResult.Success(
            calibration = calibration,
            referenceChainage = refFormatted,
            correctedChainage = correctedFormatted,
            offsetText = offsetFormatted,
            alignmentName = alignDisplay,
            details = details
        )
    }

    /**
     * Applies a Smart Chainage Correction Calibration (default 2,500 m before + 2,500 m after = 5 KM total,
     * with editable start/end boundaries, Calibration ID, lane/direction, and optional KML/KMZ append).
     */
    fun applyManualKmzCalibration(
        manualReferenceInput: String,
        originalKmzMetresOverride: Long? = null,
        gpsPointOverride: GeoPoint? = null,
        alignmentIdOverride: String? = null,
        calibrationCodeOverride: String? = null,
        startChainageMetresOverride: Long? = null,
        endChainageMetresOverride: Long? = null,
        laneOrDirectionOverride: String? = null,
        verificationStatus: com.example.model.CalibrationVerificationStatus = com.example.model.CalibrationVerificationStatus.VERIFIED,
        isManuallyAdjusted: Boolean = false,
        manuallyAdjustedFields: Set<String> = emptySet(),
        appendToProjectKmlKmz: Boolean = false,
        onResult: ((Boolean, String) -> Unit)? = null
    ) {
        val baseRoute = activeRouteData.value
        if (baseRoute == null) {
            val msg = "Import or select a KMZ/KML alignment before calibrating."
            showToast(msg, ToastType.WARNING)
            onResult?.invoke(false, msg)
            return
        }

        val (parsedManualRefMm, parseErr) = KmzCalibrationEngine.parseManualReferenceChainageMillimetres(manualReferenceInput)
        if (parsedManualRefMm == null || parseErr != null) {
            val msg = parseErr ?: "Invalid manual reference chainage."
            showToast(msg, ToastType.ERROR)
            onResult?.invoke(false, msg)
            return
        }
        val parsedManualRef = Chainage.fromMillimetres(parsedManualRefMm)

        val normalizedStartOverride = if (startChainageMetresOverride != null && endChainageMetresOverride != null) {
            minOf(startChainageMetresOverride, endChainageMetresOverride)
        } else {
            startChainageMetresOverride
        }
        val normalizedEndOverride = if (startChainageMetresOverride != null && endChainageMetresOverride != null) {
            maxOf(startChainageMetresOverride, endChainageMetresOverride)
        } else {
            endChainageMetresOverride
        }

        if (normalizedStartOverride != null && normalizedStartOverride > parsedManualRef.metres) {
            val msg = "Start chainage must be less than or equal to reference chainage."
            showToast(msg, ToastType.ERROR)
            onResult?.invoke(false, msg)
            return
        }
        if (normalizedEndOverride != null && normalizedEndOverride < parsedManualRef.metres) {
            val msg = "End chainage must be greater than or equal to reference chainage."
            showToast(msg, ToastType.ERROR)
            onResult?.invoke(false, msg)
            return
        }

        val currentAuto = _autoMatchStateFlow.value
        val effectiveAlignId = alignmentIdOverride?.takeIf { it.isNotBlank() }
            ?: selectedAlignmentId.value?.takeIf { it.isNotBlank() }
            ?: currentAuto.matchedAlignmentId.takeIf { it.isNotBlank() }
            ?: baseRoute.selectedAlignmentId
        val effectiveRoute = if (!effectiveAlignId.isNullOrBlank()) {
            baseRoute.copy(selectedAlignmentId = effectiveAlignId)
        } else {
            baseRoute
        }
        val targetAlignment = KmzCalibrationEngine.resolveEffectiveAlignment(
            routeData = effectiveRoute,
            alignmentId = effectiveAlignId,
            alignmentName = currentAuto.matchedAlignmentName.takeIf { it.isNotBlank() }
        )

        val effectiveGpsPt = gpsPointOverride ?: locationTracker.locationState.value.point
        val resolvedFromGps = if (originalKmzMetresOverride == null && effectiveGpsPt != null && targetAlignment != null) {
            KmzCalibrationEngine.resolveAlignmentPositionFromGps(
                routeData = effectiveRoute,
                alignment = targetAlignment,
                gpsPoint = effectiveGpsPt
            )
        } else null

        val resolvedOriginalKmzMm: Long? = originalKmzMetresOverride?.times(Chainage.MILLIMETRES_PER_METRE)
            ?: currentAuto.effectiveRawPreciseMillimetres?.takeIf {
                currentAuto.confidence != com.example.model.MatchConfidence.NO_MATCH
            }
            ?: currentAuto.rawUncorrectedChainage?.totalMillimetres?.takeIf {
                currentAuto.confidence != com.example.model.MatchConfidence.NO_MATCH
            }
            ?: currentAuto.effectivePreciseMillimetres?.takeIf {
                currentAuto.confidence != com.example.model.MatchConfidence.NO_MATCH &&
                    (currentAuto.source == ChainageSource.KMZ || currentAuto.source == ChainageSource.CUSTOM_CORRECTION)
            }
            ?: resolvedFromGps?.originalKmzMillimetres

        if (resolvedOriginalKmzMm == null) {
            val msg = "Waiting for valid GPS location on the KMZ/KML alignment."
            showToast(msg, ToastType.WARNING)
            onResult?.invoke(false, msg)
            return
        }
        val resolvedOriginalKmzMetres = Chainage.millimetresToRoundedMetres(resolvedOriginalKmzMm)

        val resolvedPos = KmzCalibrationEngine.resolveAlignmentPositionForOriginalChainageMillimetres(
            routeData = effectiveRoute,
            originalKmzMillimetres = resolvedOriginalKmzMm,
            targetAlignment = targetAlignment
        )
        val liveMatchedAnchorDist: Double? = when {
            currentAuto.confidence != com.example.model.MatchConfidence.NO_MATCH &&
                currentAuto.distanceAlongAlignmentMetres.isFinite() &&
                (targetAlignment == null || currentAuto.matchedAlignmentId.isBlank() ||
                    currentAuto.matchedAlignmentId == targetAlignment.id) &&
                ((currentAuto.effectiveRawPreciseMillimetres ?: currentAuto.rawUncorrectedChainage?.totalMillimetres)?.let {
                    kotlin.math.abs(it - resolvedOriginalKmzMm) <= 5_000L
                } == true) -> currentAuto.distanceAlongAlignmentMetres
            resolvedFromGps != null &&
                resolvedFromGps.distanceAlongAlignmentMetres.isFinite() &&
                kotlin.math.abs(resolvedFromGps.originalKmzMillimetres - resolvedOriginalKmzMm) <= 5_000L ->
                resolvedFromGps.distanceAlongAlignmentMetres
            else -> null
        }
        val effectiveAnchorDistanceAlongMetres = liveMatchedAnchorDist ?: resolvedPos.distanceAlongAlignmentMetres

        val currentLoc = locationTracker.locationState.value
        val effectiveGpsAccuracy = currentLoc.accuracy.takeIf { it > 0f && it.isFinite() } ?: 3.5f
        val effectiveSignedLateral = resolvedFromGps?.parallelOffset?.signedLateralOffsetMetres
            ?: currentAuto.signedLateralOffsetMetres
        val effectiveOffsetZone = resolvedFromGps?.parallelOffset?.zone
            ?: currentAuto.centerlineOffsetZone.takeIf {
                currentAuto.confidence != com.example.model.MatchConfidence.NO_MATCH
            }
            ?: com.example.model.KmzManualCalibration.resolveZoneFromSignedOffset(effectiveSignedLateral)

        val resolvedAlignId = targetAlignment?.id?.takeIf { it.isNotBlank() } ?: effectiveRoute.id
        val routeExisting = KmzCalibrationEngine.listCalibrationsForRoute(_kmzCalibrationsMap.value, effectiveRoute.id)

        // Duplicate-reference prevention: reject identical reference at same anchor unless boundaries/code changed
        if (startChainageMetresOverride == null && endChainageMetresOverride == null &&
            KmzCalibrationEngine.isDuplicateCalibration(
                calibrations = _kmzCalibrationsMap.value,
                routeId = effectiveRoute.id,
                alignmentId = resolvedAlignId,
                originalKmzMetres = resolvedOriginalKmzMetres,
                manualReferenceMetres = parsedManualRef.metres
            )
        ) {
            val dupMsg = "Duplicate calibration reference (${Chainage.formatStandardFromMillimetres(parsedManualRefMm)} at ${Chainage.formatStandardFromMillimetres(resolvedOriginalKmzMm)}) already exists."
            showToast(dupMsg, ToastType.WARNING)
            onResult?.invoke(false, dupMsg)
            return
        }

        // Update in-place if same anchor position (within 25 m) preserving editHistory
        val existingAtSameAnchor = _kmzCalibrationsMap.value.entries.firstOrNull { (_, existing) ->
            val exAlign = existing.alignmentId.ifBlank { existing.routeId }
            existing.routeId == effectiveRoute.id &&
                exAlign == resolvedAlignId &&
                kotlin.math.abs(existing.originalKmzMetres - resolvedOriginalKmzMetres) <=
                KmzCalibrationEngine.SAME_ANCHOR_MERGE_PROXIMITY_METRES
        }

        val calibration = if (existingAtSameAnchor != null) {
            KmzCalibrationEngine.editCalibration(
                existing = existingAtSameAnchor.value,
                routeData = effectiveRoute,
                alignment = targetAlignment,
                newManualReferenceMetres = parsedManualRef.metres,
                newOriginalKmzMetres = resolvedOriginalKmzMetres,
                newGpsPoint = effectiveGpsPt ?: resolvedPos.point,
                newGpsAccuracyMetres = effectiveGpsAccuracy,
                newSignedLateralOffsetMetres = effectiveSignedLateral,
                newCalibrationCode = calibrationCodeOverride,
                newStartChainageMetres = startChainageMetresOverride,
                newEndChainageMetres = endChainageMetresOverride,
                newLaneOrDirection = laneOrDirectionOverride,
                newVerificationStatus = verificationStatus,
                isManuallyAdjusted = isManuallyAdjusted,
                manuallyAdjustedFields = manuallyAdjustedFields,
                appendedToKmlKmz = if (appendToProjectKmlKmz) true else null,
                newManualReferenceMillimetres = parsedManualRefMm,
                newOriginalKmzMillimetres = resolvedOriginalKmzMm
            )
        } else {
            KmzCalibrationEngine.createCalibration(
                routeData = effectiveRoute,
                alignment = targetAlignment,
                originalKmzMetres = resolvedOriginalKmzMetres,
                manualReferenceMetres = parsedManualRef.metres,
                anchorDistanceAlongMetres = effectiveAnchorDistanceAlongMetres,
                anchorPoint = effectiveGpsPt ?: resolvedPos.point,
                gpsAccuracyMetres = effectiveGpsAccuracy,
                signedLateralOffsetMetres = effectiveSignedLateral,
                centerlineOffsetZone = effectiveOffsetZone,
                calibrationCode = calibrationCodeOverride,
                projectId = resolveActiveProjectIdForCalibration().orEmpty(),
                highwayId = _projectProfile.value.highwayId,
                laneOrDirection = laneOrDirectionOverride.orEmpty(),
                startChainageMetresOverride = startChainageMetresOverride,
                endChainageMetresOverride = endChainageMetresOverride,
                verificationStatus = verificationStatus,
                isManuallyAdjusted = isManuallyAdjusted,
                manuallyAdjustedFields = manuallyAdjustedFields,
                appendedToKmlKmz = appendToProjectKmlKmz,
                existingCalibrations = routeExisting,
                originalKmzMillimetresOverride = resolvedOriginalKmzMm,
                manualReferenceMillimetresOverride = parsedManualRefMm
            )
        }

        val recordKey = KmzCalibrationEngine.recordStorageKey(calibration)
        val updatedMap = _kmzCalibrationsMap.value.toMutableMap().apply {
            existingAtSameAnchor?.key?.let { remove(it) }
            remove(KmzCalibrationEngine.storageKey(calibration.routeId, calibration.alignmentId))
            put(recordKey, calibration)
        }.toMap()
        _kmzCalibrationsMap.value = updatedMap
        syncActiveProjectCalibrations(updatedMap)

        preferencesManager.launchSafeEdit {
            preferencesManager.saveAllKmzCalibrations(updatedMap)
        }

        // Reset only auto smoothing buffer so the calibrated offset applies immediately without touching manual LHS/RHS lock
        progressionTracker.resetAutoChainageFilterOnly()
        ChainageMatcher.resetJumpValidationState()
        lastCalculatedMatchResult = null

        val locForEval = if (currentLoc.point != null) {
            currentLoc
        } else if (effectiveGpsPt != null) {
            currentLoc.copy(
                point = effectiveGpsPt,
                accuracy = effectiveGpsAccuracy,
                status = LocationStatus.READY,
                lastFixTime = currentLoc.lastFixTime.takeIf { it > 0L } ?: System.currentTimeMillis()
            )
        } else {
            currentLoc
        }

        val seq = nextAlignmentMatchSequence()
        val refreshedMatch = computeAutoMatchForState(
            loc = locForEval,
            route = effectiveRoute,
            calibrations = updatedMap
        )
        commitAutoMatchIfLatest(
            sequence = seq,
            result = refreshedMatch,
            route = effectiveRoute,
            calibrations = updatedMap
        )
        CtecsNavigationTelemetryHub.updateTelemetry(matchResult = liveMatchResult.value)

        if (appendToProjectKmlKmz) {
            appendCalibrationsToActiveKmlKmz()
        }

        val msg = "${calibration.displayCode} Calibrated ${calibration.formattedManualReference} (${calibration.formattedOffset} • ${calibration.formattedBoundarySpan})"
        showToast(msg, ToastType.SUCCESS)
        com.example.voice.CtecsVoiceManager.speak(
            context = getApplication(),
            text = com.example.model.VoiceAnnouncementFormatter.formatCalibrationApplied(calibration.formattedManualReference),
            priority = com.example.model.VoicePriority.INFO,
            sourceModule = "calibration",
            dedupKey = "cal_${calibration.displayCode}_${calibration.formattedManualReference}",
            replaceCategoryKey = "calibration"
        )
        onResult?.invoke(true, msg)
    }

    /**
     * Edits an existing calibration reference in the Smart Calibration Chainage List:
     * - Updates manual reference chainage, start/end boundaries, calibration code, lane, and/or GPS position.
     * - Recalculates correction offset automatically and preserves edit history.
     * - Optionally updates the matching calibration entry inside the project's KML/KMZ file without duplicates.
     */
    fun editManualKmzCalibration(
        calibrationId: String,
        newManualReferenceInput: String,
        newOriginalKmzInput: String? = null,
        newGpsPointOverride: GeoPoint? = null,
        newGpsAccuracyOverride: Float? = null,
        newCalibrationCode: String? = null,
        newStartChainageMetres: Long? = null,
        newEndChainageMetres: Long? = null,
        newLaneOrDirection: String? = null,
        newVerificationStatus: com.example.model.CalibrationVerificationStatus? = null,
        isManuallyAdjusted: Boolean? = null,
        manuallyAdjustedFields: Set<String>? = null,
        syncToProjectKmlKmz: Boolean = false,
        onResult: ((Boolean, String) -> Unit)? = null
    ) {
        val baseRoute = activeRouteData.value
        if (baseRoute == null) {
            val msg = "No active KMZ/KML alignment loaded."
            showToast(msg, ToastType.WARNING)
            onResult?.invoke(false, msg)
            return
        }

        val existingEntry = _kmzCalibrationsMap.value.entries.firstOrNull { (k, cal) ->
            cal.id == calibrationId || k == calibrationId
        }
        if (existingEntry == null) {
            val msg = "Calibration reference not found."
            showToast(msg, ToastType.ERROR)
            onResult?.invoke(false, msg)
            return
        }
        val existingCal = existingEntry.value

        val (parsedManualRefMm, parseErr) = KmzCalibrationEngine.parseManualReferenceChainageMillimetres(newManualReferenceInput)
        if (parsedManualRefMm == null || parseErr != null) {
            val msg = parseErr ?: "Invalid manual reference chainage."
            showToast(msg, ToastType.ERROR)
            onResult?.invoke(false, msg)
            return
        }
        val parsedManualRef = Chainage.fromMillimetres(parsedManualRefMm)

        val parsedNewOriginalMm: Long? = if (!newOriginalKmzInput.isNullOrBlank()) {
            val (parsedOrigMm, origErr) = KmzCalibrationEngine.parseManualReferenceChainageMillimetres(newOriginalKmzInput)
            if (parsedOrigMm == null || origErr != null) {
                val msg = origErr ?: "Invalid original KMZ/KML chainage."
                showToast(msg, ToastType.ERROR)
                onResult?.invoke(false, msg)
                return
            }
            parsedOrigMm
        } else null
        val parsedNewOriginal = parsedNewOriginalMm?.let { Chainage.millimetresToRoundedMetres(it) }

        val targetAlign = KmzCalibrationEngine.resolveEffectiveAlignment(
            routeData = baseRoute,
            alignmentId = existingCal.alignmentId,
            alignmentName = existingCal.alignmentName
        )

        val effectiveOriginalMetres = parsedNewOriginal ?: existingCal.originalKmzMetres
        if (KmzCalibrationEngine.isDuplicateCalibration(
                calibrations = _kmzCalibrationsMap.value,
                routeId = existingCal.routeId,
                alignmentId = existingCal.alignmentId,
                originalKmzMetres = effectiveOriginalMetres,
                manualReferenceMetres = parsedManualRef.metres,
                excludeCalibrationId = existingCal.id
            )
        ) {
            val dupMsg = "Another calibration reference with identical values already exists."
            showToast(dupMsg, ToastType.WARNING)
            onResult?.invoke(false, dupMsg)
            return
        }

        val edited = KmzCalibrationEngine.editCalibration(
            existing = existingCal,
            routeData = baseRoute,
            alignment = targetAlign,
            newManualReferenceMetres = parsedManualRef.metres,
            newOriginalKmzMetres = parsedNewOriginal,
            newGpsPoint = newGpsPointOverride,
            newGpsAccuracyMetres = newGpsAccuracyOverride,
            newCalibrationCode = newCalibrationCode,
            newStartChainageMetres = newStartChainageMetres,
            newEndChainageMetres = newEndChainageMetres,
            newLaneOrDirection = newLaneOrDirection,
            newVerificationStatus = newVerificationStatus,
            isManuallyAdjusted = isManuallyAdjusted,
            manuallyAdjustedFields = manuallyAdjustedFields,
            appendedToKmlKmz = if (syncToProjectKmlKmz) true else null,
            newManualReferenceMillimetres = parsedManualRefMm,
            newOriginalKmzMillimetres = parsedNewOriginalMm
        )

        val newKey = KmzCalibrationEngine.recordStorageKey(edited)
        val updatedMap = _kmzCalibrationsMap.value.toMutableMap().apply {
            remove(existingEntry.key)
            put(newKey, edited)
        }.toMap()
        _kmzCalibrationsMap.value = updatedMap
        syncActiveProjectCalibrations(updatedMap)

        preferencesManager.launchSafeEdit {
            preferencesManager.saveAllKmzCalibrations(updatedMap)
        }

        progressionTracker.resetAutoChainageFilterOnly()
        ChainageMatcher.resetJumpValidationState()
        lastCalculatedMatchResult = null

        val effectiveAlignId = selectedAlignmentId.value?.takeIf { it.isNotBlank() }
            ?: baseRoute.selectedAlignmentId
        val effectiveRoute = if (!effectiveAlignId.isNullOrBlank()) {
            baseRoute.copy(selectedAlignmentId = effectiveAlignId)
        } else {
            baseRoute
        }

        val seq = nextAlignmentMatchSequence()
        val refreshedMatch = computeAutoMatchForState(
            loc = locationTracker.locationState.value,
            route = effectiveRoute,
            calibrations = updatedMap
        )
        commitAutoMatchIfLatest(
            sequence = seq,
            result = refreshedMatch,
            route = effectiveRoute,
            calibrations = updatedMap
        )
        CtecsNavigationTelemetryHub.updateTelemetry(matchResult = liveMatchResult.value)

        if (syncToProjectKmlKmz || edited.appendedToKmlKmz) {
            appendCalibrationsToActiveKmlKmz()
        }

        val msg = "Updated ${edited.displayCode} ${edited.manualReferenceChainage.format()} (${edited.formattedOffset})"
        showToast(msg, ToastType.SUCCESS)
        onResult?.invoke(true, msg)
    }

    /**
     * Deletes ONLY the selected calibration reference record from the Smart Calibration Chainage List
     * (and optionally removes ONLY that matching entry from the project's KML/KMZ file without touching
     * the original route geometry or styles).
     */
    fun deleteManualKmzCalibration(
        calibrationId: String,
        removeFromProjectKmlKmz: Boolean = false,
        onResult: ((Boolean, String) -> Unit)? = null
    ) {
        val currentMap = _kmzCalibrationsMap.value.toMutableMap()
        val matchingEntries = currentMap.entries.filter { (k, cal) ->
            cal.id == calibrationId || k == calibrationId
        }
        if (matchingEntries.isEmpty()) {
            val msg = "Calibration reference not found."
            onResult?.invoke(false, msg)
            return
        }
        val deletedRef = matchingEntries.first().value
        matchingEntries.forEach { currentMap.remove(it.key) }

        if (_manualSelectedCalibrationId.value == calibrationId) {
            _manualSelectedCalibrationId.value = null
            _calibrationSelectionMode.value = com.example.model.CalibrationSelectionMode.AUTOMATIC
        }
        if (lastActiveCalibrationIdForHysteresis == calibrationId) {
            lastActiveCalibrationIdForHysteresis = null
        }

        val updatedMap = currentMap.toMap()
        _kmzCalibrationsMap.value = updatedMap
        syncActiveProjectCalibrations(updatedMap)

        preferencesManager.launchSafeEdit {
            preferencesManager.removeKmzCalibrationById(calibrationId)
        }

        progressionTracker.resetAutoChainageFilterOnly()
        ChainageMatcher.resetJumpValidationState()
        lastCalculatedMatchResult = null

        val baseRoute = activeRouteData.value
        if (baseRoute != null) {
            val effectiveAlignId = selectedAlignmentId.value?.takeIf { it.isNotBlank() }
                ?: baseRoute.selectedAlignmentId
            val effectiveRoute = if (!effectiveAlignId.isNullOrBlank()) {
                baseRoute.copy(selectedAlignmentId = effectiveAlignId)
            } else {
                baseRoute
            }

            val seq = nextAlignmentMatchSequence()
            val refreshedMatch = computeAutoMatchForState(
                loc = locationTracker.locationState.value,
                route = effectiveRoute,
                calibrations = updatedMap
            )
            commitAutoMatchIfLatest(
                sequence = seq,
                result = refreshedMatch,
                route = effectiveRoute,
                calibrations = updatedMap
            )
            CtecsNavigationTelemetryHub.updateTelemetry(matchResult = liveMatchResult.value)

            if (removeFromProjectKmlKmz || deletedRef.appendedToKmlKmz) {
                appendCalibrationsToActiveKmlKmz()
            }
        } else {
            syncKmzCalibrationDerivedState(null, updatedMap)
        }

        val msg = "Deleted ${deletedRef.displayCode} (${deletedRef.manualReferenceChainage.format()})"
        showToast(msg, ToastType.INFO)
        onResult?.invoke(true, msg)
    }

    /**
     * Quick Calibration Switch: switches between AUTOMATIC (GPS-driven) and MANUAL calibration mode.
     * Manual selection is strictly validated against the active project and route.
     */
    fun setCalibrationSelectionMode(
        mode: com.example.model.CalibrationSelectionMode,
        manualCalibrationId: String? = null
    ) {
        val route = activeRouteData.value
        if (mode == com.example.model.CalibrationSelectionMode.MANUAL) {
            val targetId = manualCalibrationId ?: _smartCalibrationNavSummary.value.activeCalibration?.id
                ?: _routeKmzCalibrationsList.value.firstOrNull { it.isEnabled }?.id
            val candidate = _kmzCalibrationsMap.value.values.firstOrNull { it.id == targetId }
            if (route == null || candidate == null || candidate.routeId != route.id || !candidate.isEnabled) {
                showToast("Calibration is not valid for the active route/project.", ToastType.WARNING)
                return
            }
            _calibrationSelectionMode.value = com.example.model.CalibrationSelectionMode.MANUAL
            _manualSelectedCalibrationId.value = candidate.id
            lastActiveCalibrationIdForHysteresis = candidate.id
            showToast("Manual Calibration: ${candidate.displayCode} (${candidate.manualReferenceChainage.format()})", ToastType.INFO)
        } else {
            _calibrationSelectionMode.value = com.example.model.CalibrationSelectionMode.AUTOMATIC
            _manualSelectedCalibrationId.value = null
            showToast("Automatic GPS Calibration Mode active", ToastType.INFO)
        }
        recomputeCalibrationImmediately()
    }

    fun returnToAutoCalibrationMode() {
        setCalibrationSelectionMode(com.example.model.CalibrationSelectionMode.AUTOMATIC, null)
    }

    fun selectNextCalibration() {
        val summary = _smartCalibrationNavSummary.value
        val ordered = summary.allRouteCalibrations.filter { it.isEnabled }
        if (ordered.isEmpty()) return
        val next = summary.nextCalibration ?: ordered.first()
        setCalibrationSelectionMode(com.example.model.CalibrationSelectionMode.MANUAL, next.id)
    }

    fun selectPreviousCalibration() {
        val summary = _smartCalibrationNavSummary.value
        val ordered = summary.allRouteCalibrations.filter { it.isEnabled }
        if (ordered.isEmpty()) return
        val prev = summary.previousCalibration ?: ordered.last()
        setCalibrationSelectionMode(com.example.model.CalibrationSelectionMode.MANUAL, prev.id)
    }

    fun toggleCalibrationEnabled(
        calibrationId: String,
        enabled: Boolean,
        syncToKmlKmz: Boolean = false
    ) {
        val entry = _kmzCalibrationsMap.value.entries.firstOrNull { (k, c) -> c.id == calibrationId || k == calibrationId }
            ?: return
        val updatedCal = entry.value.copy(isEnabled = enabled, updatedAtMs = System.currentTimeMillis())
        val updatedMap = _kmzCalibrationsMap.value.toMutableMap().apply {
            put(entry.key, updatedCal)
        }.toMap()
        _kmzCalibrationsMap.value = updatedMap
        syncActiveProjectCalibrations(updatedMap)
        preferencesManager.launchSafeEdit { preferencesManager.saveAllKmzCalibrations(updatedMap) }
        if (!enabled && _manualSelectedCalibrationId.value == calibrationId) {
            _manualSelectedCalibrationId.value = null
            _calibrationSelectionMode.value = com.example.model.CalibrationSelectionMode.AUTOMATIC
        }
        recomputeCalibrationImmediately()
        if (syncToKmlKmz || updatedCal.appendedToKmlKmz) {
            appendCalibrationsToActiveKmlKmz()
        }
    }

    /**
     * Permanently appends/syncs verified calibrations for the active route directly inside the
     * project's existing `.kml` or `.kmz` file without modifying original route geometry or styles.
     */
    fun appendCalibrationsToActiveKmlKmz(
        onResult: ((Boolean, String) -> Unit)? = null
    ) {
        val route = activeRouteData.value
        if (route == null) {
            val msg = "No active KML/KMZ route loaded."
            showToast(msg, ToastType.WARNING)
            onResult?.invoke(false, msg)
            return
        }
        val routeCals = KmzCalibrationEngine.listCalibrationsForRoute(_kmzCalibrationsMap.value, route.id)
        val activeId = _smartCalibrationNavSummary.value.activeCalibration?.id
        val upcomingId = _smartCalibrationNavSummary.value.upcomingCalibration?.id

        viewModelScope.launch(Dispatchers.IO) {
            val result = routeRepository.syncCalibrationsToActiveRouteFile(
                calibrations = routeCals,
                activeCalibrationId = activeId,
                upcomingCalibrationId = upcomingId
            )
            if (result.success && routeCals.isNotEmpty()) {
                val updatedMap = _kmzCalibrationsMap.value.mapValues { (_, cal) ->
                    if (cal.routeId == route.id) {
                        cal.copy(
                            appendedToKmlKmz = true,
                            sourceOrigin = com.example.model.CalibrationSourceOrigin.KML_KMZ_EMBEDDED
                        )
                    } else cal
                }
                _kmzCalibrationsMap.value = updatedMap
                syncActiveProjectCalibrations(updatedMap)
                preferencesManager.launchSafeEdit {
                    preferencesManager.saveAllKmzCalibrations(updatedMap)
                }
                syncKmzCalibrationDerivedState(route = activeRouteData.value, calibrations = updatedMap)
            }
            withContext(Dispatchers.Main) {
                showToast(result.message, if (result.success) ToastType.SUCCESS else ToastType.ERROR)
                onResult?.invoke(result.success, result.message)
            }
        }
    }

    private val _cumulativeExportState = MutableStateFlow(com.example.model.CumulativeExportUiState())
    val cumulativeExportState: StateFlow<com.example.model.CumulativeExportUiState> =
        _cumulativeExportState.asStateFlow()

    fun exportCalibratedRouteFileToUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val res = routeRepository.exportActiveRouteFileToUri(uri)
            withContext(Dispatchers.Main) {
                if (res.isSuccess) {
                    showToast("Exported calibrated route: ${res.getOrNull()}", ToastType.SUCCESS)
                } else {
                    showToast("Export failed: ${res.exceptionOrNull()?.message}", ToastType.ERROR)
                }
            }
        }
    }

    /**
     * Generates and saves a validated cumulative KMZ or KML export to a user-selected SAF URI
     * asynchronously without interrupting live GPS tracking, camera capture, or ongoing calibration.
     */
    fun exportCumulativeRouteToUri(
        uri: Uri,
        format: com.example.model.CumulativeExportFormat,
        displayDestinationName: String? = null
    ) {
        val route = activeRouteData.value
        if (route == null) {
            val msg = "No active KMZ/KML route loaded for export."
            _cumulativeExportState.value = com.example.model.CumulativeExportUiState(
                isExporting = false,
                progress = 0f,
                lastMessage = msg,
                isError = true,
                updatedAtMs = System.currentTimeMillis()
            )
            showToast(msg, ToastType.WARNING)
            return
        }
        if (_cumulativeExportState.value.isExporting) return

        val verifiedRouteCals = KmzCalibrationEngine.listCalibrationsForRoute(
            calibrations = _kmzCalibrationsMap.value,
            routeId = route.id
        ).filter {
            it.isEnabled && it.verificationStatus == com.example.model.CalibrationVerificationStatus.VERIFIED
        }
        val activeCalId = _activeKmzCalibration.value?.id
        val projectId = resolveActiveProjectIdForCalibration().orEmpty()
        val laneOrDir = resolveActiveLaneOrDirectionHint().orEmpty()

        _cumulativeExportState.value = com.example.model.CumulativeExportUiState(
            isExporting = true,
            progress = 0.25f,
            activeFormat = format,
            lastMessage = "Generating cumulative ${format.displayLabel}...",
            isError = false,
            updatedAtMs = System.currentTimeMillis()
        )

        viewModelScope.launch(Dispatchers.IO) {
            _cumulativeExportState.value = _cumulativeExportState.value.copy(
                progress = 0.6f,
                lastMessage = "Validating geometry & ${verifiedRouteCals.size} verified range(s)..."
            )
            val result = routeRepository.exportCumulativeRouteToUri(
                targetUri = uri,
                routeData = route,
                calibrations = verifiedRouteCals,
                format = format,
                activeCalibrationId = activeCalId,
                projectId = projectId,
                laneOrDirection = laneOrDir,
                displayDestinationName = displayDestinationName
            )
            withContext(Dispatchers.Main) {
                if (result.isSuccess) {
                    val outcome = result.getOrThrow()
                    _cumulativeExportState.value = com.example.model.CumulativeExportUiState(
                        isExporting = false,
                        progress = 1f,
                        activeFormat = format,
                        lastSavedLocation = outcome.displayLocation,
                        lastSavedFormat = format,
                        lastMessage = outcome.message,
                        isError = false,
                        updatedAtMs = System.currentTimeMillis()
                    )
                    showToast(outcome.message, ToastType.SUCCESS)
                } else {
                    val errMsg = "Export failed: ${result.exceptionOrNull()?.message ?: "Unexpected error"}"
                    _cumulativeExportState.value = _cumulativeExportState.value.copy(
                        isExporting = false,
                        progress = 0f,
                        lastMessage = errMsg,
                        isError = true,
                        updatedAtMs = System.currentTimeMillis()
                    )
                    showToast(errMsg, ToastType.ERROR)
                }
            }
        }
    }

    /**
     * Automatically detects, validates, persists, and applies embedded calibrations stored inside
     * an imported/opened KML or KMZ file for effortless future-visit reuse.
     */
    private fun ingestEmbeddedCalibrationsFromRoute(route: RouteData, forceReingest: Boolean = false) {
        if (route.embeddedCalibrations.isEmpty()) return
        val sig = "${route.id}:${route.embeddedCalibrations.size}:${route.embeddedCalibrations.maxOfOrNull { it.updatedAtMs } ?: 0L}"
        if (!forceReingest && lastAutoIngestedRouteSignature == sig) return
        lastAutoIngestedRouteSignature = sig

        val activeProjId = resolveActiveProjectIdForCalibration()
        val activeLane = resolveActiveLaneOrDirectionHint()
        val validBound = mutableListOf<KmzManualCalibration>()
        val needsReview = mutableListOf<Pair<KmzManualCalibration, com.example.model.CalibrationValidationOutcome>>()

        for (embedded in route.embeddedCalibrations) {
            val validation = KmzCalibrationEngine.validateImportedCalibration(
                calibration = embedded,
                routeData = route,
                activeProjectId = activeProjId,
                activeLaneOrDirection = activeLane
            )
            if (validation.isValid) {
                validBound.add(KmzCalibrationEngine.bindValidatedImportedCalibration(embedded, route, validation))
            } else if (validation.requiresManualReview) {
                needsReview.add(embedded to validation)
            }
        }

        _pendingImportedCalibrationReviews.value = needsReview

        if (validBound.isNotEmpty()) {
            val updatedMap = _kmzCalibrationsMap.value.toMutableMap()
            var mergedAny = false
            for (bound in validBound) {
                val key = KmzCalibrationEngine.recordStorageKey(bound)
                val existing = updatedMap[key] ?: updatedMap.values.firstOrNull {
                    it.routeId == route.id && it.displayCode.equals(bound.displayCode, ignoreCase = true)
                }
                if (existing == null || bound.updatedAtMs >= existing.updatedAtMs) {
                    if (existing != null) {
                        updatedMap.entries.removeAll { it.value.id == existing.id }
                    }
                    updatedMap[key] = bound
                    mergedAny = true
                }
            }
            if (mergedAny) {
                val finalMap = updatedMap.toMap()
                _kmzCalibrationsMap.value = finalMap
                syncActiveProjectCalibrations(finalMap)
                preferencesManager.launchSafeEdit {
                    preferencesManager.saveAllKmzCalibrations(finalMap)
                }
            }

            val effRoute = selectedAlignmentId.value?.let { route.copy(selectedAlignmentId = it) } ?: route
            val seq = nextAlignmentMatchSequence()
            val refreshedMatch = computeAutoMatchForState(
                loc = locationTracker.locationState.value,
                route = effRoute,
                calibrations = _kmzCalibrationsMap.value
            )
            commitAutoMatchIfLatest(
                sequence = seq,
                result = refreshedMatch,
                route = effRoute,
                calibrations = _kmzCalibrationsMap.value
            )
            CtecsNavigationTelemetryHub.updateTelemetry(matchResult = liveMatchResult.value)

            val activeOrFirst = _smartCalibrationNavSummary.value.activeCalibration ?: validBound.first()
            _savedCalibrationAutoReuseNotice.value = com.example.model.SavedCalibrationAutoReuseNotice(
                calibrationId = activeOrFirst.id,
                calibrationCode = activeOrFirst.displayCode,
                startChainageFormatted = activeOrFirst.startChainage.format(),
                endChainageFormatted = activeOrFirst.endChainage.format(),
                referenceChainageFormatted = activeOrFirst.manualReferenceChainage.format()
            )
        } else if (needsReview.isNotEmpty()) {
            showToast(
                "Saved KML/KMZ calibration requires manual verification (${needsReview.first().second.reason})",
                ToastType.WARNING
            )
        }
    }

    fun dismissSavedCalibrationNotice() {
        _savedCalibrationAutoReuseNotice.value = null
    }

    fun approvePendingImportedCalibration(calibration: KmzManualCalibration) {
        val route = activeRouteData.value ?: return
        val verifiedCal = calibration.copy(
            verificationStatus = com.example.model.CalibrationVerificationStatus.VERIFIED,
            projectId = resolveActiveProjectIdForCalibration().orEmpty()
        )
        val validation = KmzCalibrationEngine.validateImportedCalibration(verifiedCal, route)
        val bound = KmzCalibrationEngine.bindValidatedImportedCalibration(verifiedCal, route, validation)
        val key = KmzCalibrationEngine.recordStorageKey(bound)
        val updatedMap = _kmzCalibrationsMap.value.toMutableMap().apply { put(key, bound) }.toMap()
        _kmzCalibrationsMap.value = updatedMap
        syncActiveProjectCalibrations(updatedMap)
        preferencesManager.launchSafeEdit { preferencesManager.saveAllKmzCalibrations(updatedMap) }
        _pendingImportedCalibrationReviews.value = _pendingImportedCalibrationReviews.value.filterNot {
            it.first.id == calibration.id
        }
        recomputeCalibrationImmediately()
        showToast("Verified & applied ${bound.displayCode} (${bound.formattedBoundarySpan})", ToastType.SUCCESS)
        com.example.voice.CtecsVoiceManager.speak(
            context = getApplication(),
            text = com.example.model.VoiceAnnouncementFormatter.formatCalibrationApplied(bound.manualReferenceChainage.format()),
            priority = com.example.model.VoicePriority.INFO,
            sourceModule = "calibration",
            dedupKey = "cal_imp_${bound.displayCode}",
            replaceCategoryKey = "calibration"
        )
    }

    fun dismissPendingImportedCalibration(calibrationId: String) {
        _pendingImportedCalibrationReviews.value = _pendingImportedCalibrationReviews.value.filterNot {
            it.first.id == calibrationId
        }
    }

    private fun recomputeCalibrationImmediately() {
        val baseRoute = activeRouteData.value ?: return
        val effectiveAlignId = selectedAlignmentId.value?.takeIf { it.isNotBlank() }
            ?: baseRoute.selectedAlignmentId
        val effectiveRoute = if (!effectiveAlignId.isNullOrBlank()) {
            baseRoute.copy(selectedAlignmentId = effectiveAlignId)
        } else {
            baseRoute
        }
        progressionTracker.resetAutoChainageFilterOnly()
        ChainageMatcher.resetJumpValidationState()
        lastCalculatedMatchResult = null
        val seq = nextAlignmentMatchSequence()
        val refreshedMatch = computeAutoMatchForState(
            loc = locationTracker.locationState.value,
            route = effectiveRoute,
            calibrations = _kmzCalibrationsMap.value
        )
        commitAutoMatchIfLatest(
            sequence = seq,
            result = refreshedMatch,
            route = effectiveRoute,
            calibrations = _kmzCalibrationsMap.value
        )
        CtecsNavigationTelemetryHub.updateTelemetry(matchResult = liveMatchResult.value)
    }

    /**
     * Resets the manual KMZ/KML calibration for the active route/alignment, restoring original KMZ/KML chainage
     * immediately without deleting any KMZ/KML files or altering manual LHS/RHS lock.
     */
    fun resetManualKmzCalibration(alignmentIdOverride: String? = null) {
        val baseRoute = activeRouteData.value ?: return
        val currentMap = _kmzCalibrationsMap.value.toMutableMap()
        if (!alignmentIdOverride.isNullOrBlank()) {
            val keysToRemove = currentMap.entries.filter { (_, cal) ->
                cal.routeId == baseRoute.id && (
                    cal.alignmentId == alignmentIdOverride ||
                        cal.alignmentId.isBlank() ||
                        cal.alignmentId == baseRoute.id
                    )
            }.map { it.key }
            keysToRemove.forEach { currentMap.remove(it) }
            currentMap.remove(KmzCalibrationEngine.storageKey(baseRoute.id, alignmentIdOverride))
        } else {
            val keysToRemove = currentMap.entries
                .filter { it.value.routeId == baseRoute.id }
                .map { it.key }
            keysToRemove.forEach { currentMap.remove(it) }
        }
        val updatedMap = currentMap.toMap()
        _kmzCalibrationsMap.value = updatedMap
        syncActiveProjectCalibrations(updatedMap)

        preferencesManager.launchSafeEdit {
            preferencesManager.removeKmzCalibration(baseRoute.id, alignmentIdOverride)
        }

        progressionTracker.resetAutoChainageFilterOnly()
        ChainageMatcher.resetJumpValidationState()
        lastCalculatedMatchResult = null

        val effectiveAlignId = alignmentIdOverride?.takeIf { it.isNotBlank() }
            ?: selectedAlignmentId.value?.takeIf { it.isNotBlank() }
            ?: baseRoute.selectedAlignmentId
        val effectiveRoute = if (!effectiveAlignId.isNullOrBlank()) {
            baseRoute.copy(selectedAlignmentId = effectiveAlignId)
        } else {
            baseRoute
        }

        val seq = nextAlignmentMatchSequence()
        val refreshedMatch = computeAutoMatchForState(
            loc = locationTracker.locationState.value,
            route = effectiveRoute,
            calibrations = updatedMap
        )
        commitAutoMatchIfLatest(
            sequence = seq,
            result = refreshedMatch,
            route = effectiveRoute,
            calibrations = updatedMap
        )
        CtecsNavigationTelemetryHub.updateTelemetry(matchResult = liveMatchResult.value)

        showToast("Reset to original KMZ/KML chainage", ToastType.INFO)
    }

    fun updateSide(side: RoadSide) {
        val nowMs = System.currentTimeMillis()
        val writeVersion: Long
        val updatedPrefs: com.example.model.SmartDirectionPreferences
        synchronized(smartDirectionMutationLock) {
            updatedPrefs = _smartDirectionPreferences.value.copy(
                controlMode = com.example.model.DirectionControlMode.MANUAL_OVERRIDE,
                manualOverrideSide = side.label,
                manualSelectedAtMs = nowMs
            )
            smartDirectionWriteVersion += 1L
            writeVersion = smartDirectionWriteVersion
            _smartDirectionPreferences.value = updatedPrefs
        }
        val normalizedLabel = updatedPrefs.normalizedManualSide ?: side.label
        manualDirectionInactivityJob?.cancel()
        manualDirectionInactivityJob = null
        CtecsNavigationTelemetryHub.sharedDirectionManager.onManualDirectionSelected(normalizedLabel, nowMs)
        progressionTracker.setManualSide(normalizedLabel)
        CtecsNavigationTelemetryHub.updateTelemetry(directionPreferences = updatedPrefs)
        _projectProfile.update { it.copy(roadSide = side) }

        // Synchronously recompute carriageway-matched chainage & publish locked manual direction state
        // so Home, Camera, Screensaver, Survey, and Notifications stay 100% consistent immediately.
        val loc = locationTracker.locationState.value
        val route = activeRouteData.value
        if (route != null && loc.point != null && !isGpsLocationUnavailableOrInvalid(loc)) {
            progressionTracker.resetAutoChainageFilterOnly()
            val seq = nextAlignmentMatchSequence()
            val refreshed = computeAutoMatchForState(loc, route, _kmzCalibrationsMap.value)
            commitAutoMatchIfLatest(
                sequence = seq,
                result = refreshed,
                route = route,
                calibrations = _kmzCalibrationsMap.value
            )
        } else {
            val seq = nextAlignmentMatchSequence()
            val currentMatch = _autoMatchStateFlow.value
            val dirState = evaluateAndPublishSmartDirection(loc, currentMatch, route)
            commitAutoMatchIfLatest(
                sequence = seq,
                result = currentMatch.copy(
                    detectedSide = dirState.confirmedSide ?: normalizedLabel,
                    smartDirectionState = dirState
                ),
                syncDerived = false
            )
        }

        // Sync active recording survey road side when a binary/BHS manual option is chosen
        val activeSurvey = surveyManager.activeSession.value
        if (activeSurvey != null && activeSurvey.status == com.example.survey.model.SurveyStatus.RECORDING) {
            val surveySide = when (side) {
                RoadSide.LHS -> com.example.survey.model.RoadSide.LHS
                RoadSide.RHS -> com.example.survey.model.RoadSide.RHS
                RoadSide.BOTH -> com.example.survey.model.RoadSide.BHS
                else -> null
            }
            if (surveySide != null && activeSurvey.roadSide != surveySide) {
                viewModelScope.launch { surveyManager.updateRoadSide(surveySide) }
            }
        }

        preferencesManager.launchSafeEdit {
            try {
                preferencesManager.updateSmartDirectionPreferences(updatedPrefs)
                preferencesManager.editProjectProfile { it.copy(roadSide = side) }
            } finally {
                synchronized(smartDirectionMutationLock) {
                    if (writeVersion > smartDirectionFlushedVersion) {
                        smartDirectionFlushedVersion = writeVersion
                    }
                }
            }
        }
    }

    fun resetSideToAuto() {
        val writeVersion: Long
        val updatedPrefs: com.example.model.SmartDirectionPreferences
        synchronized(smartDirectionMutationLock) {
            updatedPrefs = _smartDirectionPreferences.value.copy(
                controlMode = com.example.model.DirectionControlMode.AUTO,
                manualOverrideSide = null,
                manualSelectedAtMs = 0L
            )
            smartDirectionWriteVersion += 1L
            writeVersion = smartDirectionWriteVersion
            _smartDirectionPreferences.value = updatedPrefs
        }
        manualDirectionInactivityJob?.cancel()
        manualDirectionInactivityJob = null
        CtecsNavigationTelemetryHub.sharedDirectionManager.onAutoModeSelected()
        progressionTracker.clearManualSide()
        CtecsNavigationTelemetryHub.updateTelemetry(directionPreferences = updatedPrefs)

        // Synchronously hand control back to automatic GPS + KMZ/KML road-alignment detection & recompute match
        val loc = locationTracker.locationState.value
        val route = activeRouteData.value
        if (route != null && loc.point != null && !isGpsLocationUnavailableOrInvalid(loc)) {
            progressionTracker.resetAutoChainageFilterOnly()
            val seq = nextAlignmentMatchSequence()
            val refreshed = computeAutoMatchForState(loc, route, _kmzCalibrationsMap.value)
            commitAutoMatchIfLatest(
                sequence = seq,
                result = refreshed,
                route = route,
                calibrations = _kmzCalibrationsMap.value
            )
        } else {
            val seq = nextAlignmentMatchSequence()
            val currentMatch = _autoMatchStateFlow.value
            val dirState = evaluateAndPublishSmartDirection(loc, currentMatch, route)
            commitAutoMatchIfLatest(
                sequence = seq,
                result = currentMatch.copy(
                    detectedSide = dirState.confirmedSide ?: "Unknown",
                    smartDirectionState = dirState
                ),
                syncDerived = false
            )
        }

        preferencesManager.launchSafeEdit {
            try {
                preferencesManager.updateSmartDirectionPreferences(updatedPrefs)
            } finally {
                synchronized(smartDirectionMutationLock) {
                    if (writeVersion > smartDirectionFlushedVersion) {
                        smartDirectionFlushedVersion = writeVersion
                    }
                }
            }
        }
        viewModelScope.launch {
            _uiMessages.emit(UiMessage.Info("Direction set to Auto (KMZ/KML Offset)"))
        }
    }

    fun updateAlignmentDirectionConvention(convention: com.example.model.AlignmentDirectionConvention) {
        val updatedPrefs = _smartDirectionPreferences.value.copy(alignmentConvention = convention)
        _smartDirectionPreferences.value = updatedPrefs
        CtecsNavigationTelemetryHub.updateTelemetry(directionPreferences = updatedPrefs)
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "alignment_direction_convention",
            sectionKey = "chainage",
            valueSignature = updatedPrefs.hashCode()
        ) {
            preferencesManager.executeSafeEdit {
                preferencesManager.updateSmartDirectionPreferences(updatedPrefs)
            }
        }
    }

    fun updateLane(lane: String) {
        val clean = lane.trim()
        _projectProfile.update { it.copy(lane = clean) }
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "project_profile",
            sectionKey = "project",
            valueSignature = _projectProfile.value.hashCode()
        ) {
            preferencesManager.executeSafeEdit {
                preferencesManager.editProjectProfile { it.copy(lane = clean) }
            }
        }
    }

    fun updateActivity(activity: String) {
        val clean = activity.trim()
        _projectProfile.update { it.copy(activity = clean) }
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "project_profile",
            sectionKey = "project",
            valueSignature = _projectProfile.value.hashCode()
        ) {
            preferencesManager.executeSafeEdit {
                preferencesManager.editProjectProfile { it.copy(activity = clean) }
            }
        }
    }

    fun updateSubActivity(subActivity: String) {
        val clean = subActivity.trim()
        _projectProfile.update { it.copy(subActivity = clean) }
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "project_profile",
            sectionKey = "project",
            valueSignature = _projectProfile.value.hashCode()
        ) {
            preferencesManager.executeSafeEdit {
                preferencesManager.editProjectProfile { it.copy(subActivity = clean) }
            }
        }
    }

    fun updateCustomDescription(description: String) {
        val clean = description.trim()
        _projectProfile.update { it.copy(customDescription = clean) }
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "project_profile",
            sectionKey = "project",
            valueSignature = _projectProfile.value.hashCode(),
            debounceMs = com.example.settings.SettingsAutoSaveCoordinator.CONTINUOUS_INPUT_DEBOUNCE_MS
        ) {
            preferencesManager.executeSafeEdit {
                preferencesManager.editProjectProfile { it.copy(customDescription = clean) }
            }
        }
    }

    fun updateWorkType(workType: String) {
        val clean = workType.trim()
        _projectProfile.update { it.copy(workType = clean) }
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "project_profile",
            sectionKey = "project",
            valueSignature = _projectProfile.value.hashCode()
        ) {
            preferencesManager.executeSafeEdit {
                preferencesManager.editProjectProfile { it.copy(workType = clean) }
            }
        }
    }

    fun saveProjectProfile(profile: ProjectProfile) {
        _projectProfile.value = profile
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "project_profile",
            sectionKey = "project",
            valueSignature = profile.hashCode()
        ) {
            preferencesManager.executeSafeEdit {
                preferencesManager.updateProjectProfile(profile)
                syncProjectToRepository(profile)
            }
        }
        viewModelScope.launch {
            _uiMessages.emit(UiMessage.Success("Project profile saved"))
        }
    }

    fun saveProjectProfileSilent(profile: ProjectProfile) {
        _projectProfile.value = profile
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "project_profile",
            sectionKey = "project",
            valueSignature = profile.hashCode(),
            debounceMs = com.example.settings.SettingsAutoSaveCoordinator.CONTINUOUS_INPUT_DEBOUNCE_MS
        ) {
            preferencesManager.executeSafeEdit {
                preferencesManager.updateProjectProfile(profile)
                syncProjectToRepository(profile)
            }
        }
    }

    private suspend fun syncProjectToRepository(profile: ProjectProfile) {
        if (profile.highwayId.isNotBlank()) {
            val existing = smartHighwayRepository.getProjectById(profile.highwayId)
            val updated = existing?.copy(
                name = profile.highwayId,
                contractorName = profile.packageSection.ifBlank { existing.contractorName },
                startChainage = profile.startChainage.ifBlank { existing.startChainage },
                endChainage = profile.endChainage.ifBlank { existing.endChainage }
            ) ?: com.example.data.HighwayProjectEntity(
                id = profile.highwayId,
                name = profile.highwayId,
                contractorName = profile.packageSection,
                startChainage = profile.startChainage,
                endChainage = profile.endChainage
            )
            smartHighwayRepository.saveProject(updated)
        }
    }

    fun saveDefinedProjects(projects: List<DefinedProject>) {
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "defined_projects",
            sectionKey = "project",
            valueSignature = projects.hashCode()
        ) {
            preferencesManager.executeSafeEdit {
                preferencesManager.updateDefinedProjects(projects)
            }
        }
    }

    fun addDefinedProject(project: DefinedProject) {
        preferencesManager.launchSafeEdit {
            val current = definedProjects.value.toMutableList()
            val index = current.indexOfFirst { it.name.equals(project.name, ignoreCase = true) }
            if (index >= 0) {
                current[index] = project
            } else {
                current.add(0, project)
            }
            preferencesManager.updateDefinedProjects(current)
        }
    }

    fun removeDefinedProject(name: String) {
        preferencesManager.launchSafeEdit {
            val current = definedProjects.value.filterNot { it.name.equals(name, ignoreCase = true) }
            preferencesManager.updateDefinedProjects(current)
        }
    }

    suspend fun getActiveRouteExportData(): Pair<String, ByteArray>? {
        return routeRepository.getActiveRouteBytes()
    }

    fun importRouteFromBytes(bytes: ByteArray, fileName: String, displayName: String, onComplete: ((Boolean, String) -> Unit)? = null) {
        viewModelScope.launch {
            val result = routeRepository.importRouteFromBytes(bytes, fileName, displayName)
            if (result.isSuccess) {
                val route = result.getOrNull()
                val msg = "Alignment imported: ${route?.name ?: fileName} (${route?.markers?.size ?: 0} markers)"
                showToast(msg, ToastType.SUCCESS)
                onComplete?.invoke(true, msg)
            } else {
                val err = result.exceptionOrNull()?.message ?: "Failed to import KMZ/KML"
                showToast(err, ToastType.ERROR)
                onComplete?.invoke(false, err)
            }
        }
    }

    fun saveOverlayConfig(config: OverlayConfig) {
        _overlayConfig.value = config
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "overlay_config",
            sectionKey = "timestamp",
            valueSignature = config.hashCode()
        ) {
            preferencesManager.executeSafeEdit {
                preferencesManager.updateOverlayConfig(config)
            }
        }
        viewModelScope.launch {
            _uiMessages.emit(UiMessage.Success("Overlay configuration saved"))
        }
    }

    fun saveOverlayConfigSilent(config: OverlayConfig) {
        _overlayConfig.value = config
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "overlay_config",
            sectionKey = "timestamp",
            valueSignature = config.hashCode()
        ) {
            preferencesManager.executeSafeEdit {
                preferencesManager.updateOverlayConfig(config)
            }
        }
    }

    fun resetMiniMapDefaults() {
        preferencesManager.launchSafeEdit {
            preferencesManager.editOverlayConfig { current ->
                current.copy(
                    showMapInset = true,
                    photoMiniMap = com.example.model.MiniMapStyleConfig(),
                    videoMiniMap = com.example.model.MiniMapStyleConfig()
                )
            }
            preferencesManager.updateMiniMapViewDistance(
                com.example.ui.map.MiniMapViewDistancePreference()
            )
        }
        recenterHomeMiniMap()
        viewModelScope.launch {
            _uiMessages.emit(UiMessage.Info("Mini Map settings reset to default"))
        }
    }

    fun saveCameraSettings(settings: com.example.model.CameraSettings) {
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "camera_settings",
            sectionKey = "camera",
            valueSignature = settings.hashCode()
        ) {
            preferencesManager.executeSafeEdit {
                preferencesManager.updateCameraSettings(settings)
            }
        }
        viewModelScope.launch {
            _uiMessages.emit(UiMessage.Success("Camera settings saved"))
        }
    }

    fun saveCameraSettingsSilent(settings: com.example.model.CameraSettings) {
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "camera_settings",
            sectionKey = "camera",
            valueSignature = settings.hashCode()
        ) {
            preferencesManager.executeSafeEdit {
                preferencesManager.updateCameraSettings(settings)
            }
        }
    }

    fun toggleRecordAudio() {
        viewModelScope.launch {
            val updated = preferencesManager.editCameraSettings { current ->
                current.copy(recordAudio = !current.recordAudio)
            }
            val state = if (updated.recordAudio) "enabled" else "disabled"
            showToast("Audio recording $state", ToastType.SETTINGS_SAVED)
        }
    }

    fun setCaptureMode(mode: com.example.model.CaptureMode) {
        _captureMode.value = mode
        preferencesManager.launchSafeEdit {
            preferencesManager.updateCaptureMode(mode)
        }
    }

    fun setCameraMode(mode: CameraMode) {
        preferencesManager.launchSafeEdit {
            preferencesManager.editCameraSettings { current ->
                current.copy(cameraMode = mode)
            }
            preferencesManager.editOverlayConfig { current ->
                when (mode) {
                    CameraMode.HIGHWAY -> current.copy(
                        showTimestamp = true,
                        showCoordinates = true,
                        showChainage = true,
                        showMapInset = true,
                        showProjectInfo = true,
                        showCompass = true,
                        showAltitude = true,
                        showAccuracy = true
                    )
                    CameraMode.NORMAL -> current.copy(
                        showTimestamp = true,
                        showCoordinates = false,
                        showChainage = false,
                        showMapInset = false,
                        showProjectInfo = false,
                        showCompass = false,
                        showAltitude = false,
                        showAccuracy = false
                    )
                    CameraMode.TIMESTAMP -> current.copy(
                        showTimestamp = true,
                        showCoordinates = false,
                        showChainage = false,
                        showMapInset = false,
                        showProjectInfo = false,
                        showCompass = false,
                        showAltitude = false,
                        showAccuracy = false
                    )
                    CameraMode.LOCATION -> current.copy(
                        showTimestamp = true,
                        showCoordinates = true,
                        showChainage = false,
                        showMapInset = true,
                        showProjectInfo = false,
                        showCompass = true,
                        showAltitude = true,
                        showAccuracy = true
                    )
                    CameraMode.CUSTOM -> current
                }
            }
        }
        viewModelScope.launch {
            _uiMessages.emit(UiMessage.Info("Mode: ${mode.label}"))
        }
    }

    fun setZoomRatio(ratio: Float) {
        if (!ratio.isFinite()) return
        _currentZoomRatio.value = ratio.coerceIn(0.25f, 200.0f)
    }

    fun setExposureCompensation(ev: Int) {
        val clamped = ev.coerceIn(-4, 4)
        _exposureCompensation.value = clamped
        preferencesManager.launchSafeEdit {
            preferencesManager.editCameraSettings { current ->
                current.copy(exposureCompensationStep = clamped)
            }
        }
    }

    fun setCameraAutoBrightness(enabled: Boolean) {
        if (enabled) {
            _exposureCompensation.value = 0
            _captureExposureNormalized.value = CameraBrightnessEngine.NEUTRAL_EXPOSURE_LEVEL
            _captureExposureEvStops.value = 0f
        }
        preferencesManager.launchSafeEdit {
            preferencesManager.editCameraSettings { current ->
                current.copy(
                    autoBrightnessEnabled = enabled,
                    exposureCompensationStep = if (enabled) 0 else current.exposureCompensationStep
                )
            }
        }
    }

    fun setCameraManualBrightness(normalizedLevel: Float) {
        val clamped = CameraBrightnessEngine.clampNormalizedExposure(normalizedLevel)
        _captureExposureNormalized.value = clamped
        preferencesManager.launchSafeEdit {
            preferencesManager.editCameraSettings { current ->
                current.copy(
                    autoBrightnessEnabled = false,
                    manualPreviewBrightness = clamped
                )
            }
        }
    }

    fun updateCaptureExposureTelemetry(
        normalizedLevel: Float,
        evStops: Float,
        hardwareEvSupported: Boolean
    ) {
        _captureExposureNormalized.value = CameraBrightnessEngine.clampNormalizedExposure(normalizedLevel)
        _captureExposureEvStops.value = evStops
        _captureExposureHardwareSupported.value = hardwareEvSupported
    }

    fun cycleTimer() {
        viewModelScope.launch {
            val updated = preferencesManager.editCameraSettings { current ->
                val next = when (current.captureTimer) {
                    com.example.model.CaptureTimer.OFF -> com.example.model.CaptureTimer.SEC_3
                    com.example.model.CaptureTimer.SEC_3 -> com.example.model.CaptureTimer.SEC_5
                    com.example.model.CaptureTimer.SEC_5 -> com.example.model.CaptureTimer.SEC_10
                    com.example.model.CaptureTimer.SEC_10 -> com.example.model.CaptureTimer.OFF
                }
                current.copy(captureTimer = next)
            }
            _uiMessages.emit(UiMessage.Info("Timer: ${updated.captureTimer.label}"))
        }
    }

    fun cycleGrid() {
        viewModelScope.launch {
            val updated = preferencesManager.editCameraSettings { current ->
                val next = when (current.gridMode) {
                    com.example.model.CameraGridMode.OFF -> com.example.model.CameraGridMode.GRID_3X3
                    com.example.model.CameraGridMode.GRID_3X3 -> com.example.model.CameraGridMode.GRID_4X4
                    com.example.model.CameraGridMode.GRID_4X4 -> com.example.model.CameraGridMode.OFF
                }
                current.copy(gridMode = next)
            }
            _uiMessages.emit(UiMessage.Info("Grid: ${updated.gridMode.label}"))
        }
    }

    fun cycleCameraCropMode() {
        viewModelScope.launch {
            val updated = preferencesManager.editCameraSettings { current ->
                current.copy(cropMode = current.cropMode.next())
            }
            showToast("Frame: ${updated.cropMode.label}", ToastType.INFO)
        }
    }

    fun setCameraCropMode(mode: com.example.model.CameraCropMode) {
        viewModelScope.launch {
            val updated = preferencesManager.editCameraSettings { current ->
                current.copy(cropMode = mode)
            }
            showToast("Frame: ${updated.cropMode.label}", ToastType.INFO)
        }
    }

    private val videoSnapshotsTimeline = mutableListOf<CaptureSnapshot>()
    private val videoChainageHistory = mutableListOf<com.example.model.VideoChainageHistorySample>()
    private var videoTickerJob: kotlinx.coroutines.Job? = null
    private var videoChainageCollectorJob: kotlinx.coroutines.Job? = null
    @Volatile
    private var videoRecordingActiveElapsedMs: Long = 0L
    @Volatile
    private var videoSegmentStartWallMs: Long = 0L

    fun getVideoChainageHistorySnapshot(): List<com.example.model.VideoChainageHistorySample> =
        synchronized(videoChainageHistory) { videoChainageHistory.toList() }

    fun getVideoSnapshotsTimelineCopy(): List<CaptureSnapshot> =
        synchronized(videoSnapshotsTimeline) { videoSnapshotsTimeline.toList() }

    private fun computeCurrentVideoElapsedMs(nowMs: Long = System.currentTimeMillis()): Long {
        return if (_isRecording.value && !_isRecordingPaused.value && videoSegmentStartWallMs > 0L) {
            videoRecordingActiveElapsedMs + (nowMs - videoSegmentStartWallMs).coerceAtLeast(0L)
        } else {
            videoRecordingActiveElapsedMs
        }
    }

    private fun recordVideoTimelineSample(nowMs: Long = System.currentTimeMillis()) {
        val elapsedMs = computeCurrentVideoElapsedMs(nowMs)
        val snap = createCurrentSnapshot().copy(
            timestamp = nowMs,
            videoElapsedMs = elapsedMs
        )
        synchronized(videoSnapshotsTimeline) {
            videoSnapshotsTimeline.add(snap)
        }
        synchronized(videoChainageHistory) {
            val match = snap.matchResult
            videoChainageHistory.add(
                com.example.model.VideoChainageHistorySample(
                    wallTimestampMs = nowMs,
                    recordingElapsedMs = elapsedMs,
                    chainageMetres = match.chainage?.metres,
                    chainageLabel = snap.displayChainage,
                    source = match.source,
                    manualMode = match.manualChainageMode,
                    travelDirection = match.travelDirection,
                    roadSide = match.smartDirectionState?.confirmedSide
                        ?: match.detectedSide.takeIf { it.equals("LHS", ignoreCase = true) || it.equals("RHS", ignoreCase = true) }
                        ?: "Unknown",
                    latitude = snap.location?.latitude,
                    longitude = snap.location?.longitude,
                    gpsAccuracy = snap.gpsAccuracy,
                    isGpsRetained = snap.isGpsRetained || match.isUncertain
                )
            )
        }
    }

    fun createCurrentSnapshot(forcedRotation: Int? = null): CaptureSnapshot {
        val nowMs = System.currentTimeMillis()
        val rot = forcedRotation ?: rotationDegrees.value.toInt()
        val currentOverlayCfg = overlayConfig.value
        val currentCamCfg = cameraSettings.value
        val shouldIncludeLoc = currentOverlayCfg.showLocationName ||
            (currentOverlayCfg.showWeatherInfo && currentOverlayCfg.weatherShowLocationName)
        val locName = if (shouldIncludeLoc) {
            currentLocationName.value
                .ifBlank { currentOverlayCfg.lastDetectedLocationName }
                .trim()
        } else ""
        val liveLoc = locationState.value.point
        val liveBearing = locationState.value.bearing
        val liveSpeed = locationState.value.speed
        if (liveLoc != null) {
            _lastValidLocation.value = liveLoc
        }
        if (liveBearing != null) {
            lastValidGpsBearing = liveBearing
        }
        val retainedLoc = liveLoc ?: _lastValidLocation.value
        val retainedBearing = mapHeadingState.value.headingDegrees ?: liveBearing ?: lastValidGpsBearing
        // Non-blocking synchronous read of capture-time weather observation (never delays shutter)
        val (weatherObs, isWeatherFresh) = weatherRepository.getObservationForCapture(
            captureTimeMs = nowMs,
            omitIfStale = currentOverlayCfg.weatherOmitIfStale
        )
        val latestDir = smartDirectionState.value
        val synchronizedMatch = cameraMatchResult.value.let { current ->
            if (current.smartDirectionState == latestDir) {
                current
            } else {
                current.copy(
                    detectedSide = latestDir.confirmedSide ?: "Unknown",
                    smartDirectionState = latestDir
                )
            }
        }
        return CaptureSnapshot(
            timestamp = nowMs,
            location = liveLoc,
            locationName = locName,
            gpsAccuracy = locationState.value.accuracy,
            bearing = liveBearing,
            matchResult = synchronizedMatch,
            projectProfile = projectProfile.value,
            overlayConfig = currentOverlayCfg,
            activeRoute = activeRouteData.value,
            deviceRotationDegrees = rot,
            compassHeading = compassState.value.displayHeading,
            compassAzimuth = compassState.value.azimuthDegrees,
            speedMps = liveSpeed,
            filenameFormatPreset = currentCamCfg.filenameFormatPreset,
            customFilenamePrefix = currentCamCfg.customFilenamePrefix,
            isDarkTheme = themeMode.value != "light",
            lastValidLocation = retainedLoc,
            lastValidBearing = retainedBearing,
            isGpsRetained = (liveLoc == null && retainedLoc != null),
            isVideoCapture = (_captureMode.value == com.example.model.CaptureMode.VIDEO || _isRecording.value),
            weatherObservation = weatherObs,
            weatherIsFreshAtCapture = isWeatherFresh,
            is24HourFormat = currentCamCfg.is24HourFormat,
            coordinateFormat = currentCamCfg.coordinateFormat,
            photoJpegQuality = 98,
            preserveExif = currentCamCfg.preserveExif,
            videoQualityPreset = currentCamCfg.videoQualityPreset,
            videoOutputSizeOptimization = currentCamCfg.videoOutputSizeOptimization,
            targetVideoFps = currentCamCfg.videoFps,
            cropMode = currentCamCfg.cropMode,
            videoElapsedMs = if (_isRecording.value) computeCurrentVideoElapsedMs(nowMs) else null
        )
    }

    fun onVideoRecordingStarted(nowMs: Long = System.currentTimeMillis()) {
        _isRecording.value = true
        _isRecordingPaused.value = false
        _recordingDurationSeconds.value = 0
        videoRecordingActiveElapsedMs = 0L
        videoSegmentStartWallMs = nowMs
        CtecsNavigationTelemetryHub.sharedDirectionManager.onVideoRecordingStateChanged(true)
        val micEnabled = cameraSettings.value.recordAudio
        CtecsNavigationTelemetryHub.updateTelemetry(
            isCameraOrSurveyRecording = true,
            isMicAudioRecordingActive = micEnabled
        )
        if (!micEnabled) {
            com.example.voice.CtecsVoiceManager.speak(
                context = getApplication(),
                text = com.example.model.VoiceAnnouncementFormatter.formatCameraEvent("Video recording started"),
                priority = com.example.model.VoicePriority.SURVEY_CAMERA,
                sourceModule = "camera",
                dedupKey = "camera_video_start",
                cooldownMs = 2_000L,
                replaceCategoryKey = "camera_status"
            )
        }
        synchronized(videoSnapshotsTimeline) {
            videoSnapshotsTimeline.clear()
        }
        synchronized(videoChainageHistory) {
            videoChainageHistory.clear()
        }
        recordVideoTimelineSample(nowMs)
        videoTickerJob?.cancel()
        videoTickerJob = viewModelScope.launch {
            while (_isRecording.value) {
                kotlinx.coroutines.delay(1000L)
                if (_isRecording.value && !_isRecordingPaused.value) {
                    _recordingDurationSeconds.value += 1
                    recordVideoTimelineSample()
                }
            }
        }
        videoChainageCollectorJob?.cancel()
        videoChainageCollectorJob = viewModelScope.launch {
            var lastRecordedChainage: Long? = cameraMatchResult.value.chainage?.metres
            var lastRecordedSide: String = cameraMatchResult.value.smartDirectionState?.confirmedSide ?: cameraMatchResult.value.detectedSide
            var lastRecordedSource: com.example.model.ChainageSource = cameraMatchResult.value.source
            var lastRecordedCorrection: String? = cameraMatchResult.value.correctionPointInfo
            var lastRecordedMs = nowMs
            cameraMatchResult.collect { match ->
                if (_isRecording.value && !_isRecordingPaused.value) {
                    val m = match.chainage?.metres
                    val side = match.smartDirectionState?.confirmedSide ?: match.detectedSide
                    val t = System.currentTimeMillis()
                    val structuralChange = match.source != lastRecordedSource ||
                        match.correctionPointInfo != lastRecordedCorrection ||
                        side != lastRecordedSide
                    if (structuralChange || (m != lastRecordedChainage && (t - lastRecordedMs) >= 150L)) {
                        lastRecordedChainage = m
                        lastRecordedSide = side
                        lastRecordedSource = match.source
                        lastRecordedCorrection = match.correctionPointInfo
                        lastRecordedMs = t
                        recordVideoTimelineSample(t)
                    }
                }
            }
        }
    }

    fun onVideoRecordingTick(seconds: Int) {
        _recordingDurationSeconds.value = seconds
    }

    fun onVideoRecordingPaused(paused: Boolean, nowMs: Long = System.currentTimeMillis()) {
        val wasPaused = _isRecordingPaused.value
        if (paused == wasPaused) return
        if (paused) {
            if (_isRecording.value && videoSegmentStartWallMs > 0L) {
                videoRecordingActiveElapsedMs += (nowMs - videoSegmentStartWallMs).coerceAtLeast(0L)
                recordVideoTimelineSample(nowMs)
            }
            _isRecordingPaused.value = true
        } else {
            _isRecordingPaused.value = false
            if (_isRecording.value) {
                videoSegmentStartWallMs = nowMs
                recordVideoTimelineSample(nowMs)
            }
        }
    }

    fun onVideoRecordingStopped(nowMs: Long = System.currentTimeMillis()) {
        if (_isRecording.value && !_isRecordingPaused.value && videoSegmentStartWallMs > 0L) {
            videoRecordingActiveElapsedMs += (nowMs - videoSegmentStartWallMs).coerceAtLeast(0L)
            recordVideoTimelineSample(nowMs)
        }
        val recordedMs = videoRecordingActiveElapsedMs.coerceAtLeast(0L)
        if (recordedMs > 0L) {
            localUsageAnalytics.recordVideoRecording(recordedMs)
        }
        _isRecording.value = false
        _isRecordingPaused.value = false
        _recordingDurationSeconds.value = 0
        videoTickerJob?.cancel()
        videoChainageCollectorJob?.cancel()
        CtecsNavigationTelemetryHub.sharedDirectionManager.onVideoRecordingStateChanged(false)
        CtecsNavigationTelemetryHub.updateTelemetry(
            isCameraOrSurveyRecording = false,
            isMicAudioRecordingActive = false
        )
        com.example.voice.CtecsVoiceManager.speak(
            context = getApplication(),
            text = com.example.model.VoiceAnnouncementFormatter.formatCameraEvent("Video recording stopped"),
            priority = com.example.model.VoicePriority.SURVEY_CAMERA,
            sourceModule = "camera",
            dedupKey = "camera_video_stop",
            cooldownMs = 2_000L,
            replaceCategoryKey = "camera_status"
        )
    }

    fun processRecordedVideo(
        context: android.content.Context,
        rawVideoFile: java.io.File,
        forcedRotation: Int? = null,
        hasRealtimeOverlay: Boolean = true
    ) {
        val appContext = context.applicationContext
        val timelineCopy = synchronized(videoSnapshotsTimeline) { videoSnapshotsTimeline.toList() }
        val historyCopy = synchronized(videoChainageHistory) { videoChainageHistory.toList() }
        val defaultSnapshot = createCurrentSnapshot(forcedRotation)

        val addrText = if (defaultSnapshot.locationName.isNotBlank() && !defaultSnapshot.locationName.equals("None", ignoreCase = true)) {
            defaultSnapshot.locationName
        } else if (defaultSnapshot.overlayConfig.locationAddressOption != "None") {
            defaultSnapshot.overlayConfig.customAddressText.ifBlank { defaultSnapshot.overlayConfig.locationAddressOption }
        } else {
            defaultSnapshot.projectProfile.highwayId
        }
        val fileName = com.example.data.PhotoRepository.buildCustomFileName(
            preset = cameraSettings.value.filenameFormatPreset,
            prefix = cameraSettings.value.customFilenamePrefix,
            timestamp = defaultSnapshot.timestamp,
            chainage = defaultSnapshot.displayChainage,
            address = addrText,
            roadName = defaultSnapshot.projectProfile.highwayId,
            tag = defaultSnapshot.overlayConfig.customTag,
            project = defaultSnapshot.projectProfile.highwayId,
            stretch = defaultSnapshot.projectProfile.packageSection,
            side = defaultSnapshot.projectProfile.roadSide.label,
            lane = defaultSnapshot.projectProfile.lane,
            workType = defaultSnapshot.projectProfile.workType,
            activity = defaultSnapshot.projectProfile.activity,
            subActivity = defaultSnapshot.projectProfile.subActivity,
            isVideo = true
        )

        val localDir = java.io.File(
            appContext.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: appContext.filesDir,
            "HighwayCamera"
        ).apply { mkdirs() }
        val finalFile = java.io.File(localDir, fileName)

        val request = com.example.video.VideoExportRequest(
            sourceFile = rawVideoFile,
            destinationFile = finalFile,
            fileName = fileName,
            cropMode = defaultSnapshot.cropMode,
            hasRealtimeOverlay = hasRealtimeOverlay,
            requireOverlayBurnIn = !hasRealtimeOverlay,
            snapshotsTimeline = timelineCopy,
            defaultSnapshot = defaultSnapshot,
            deleteSourceAfterSuccess = true,
            publishToMediaStore = true,
            enableSmartSizeOptimization = defaultSnapshot.videoOutputSizeOptimization
        )

        val enqueued = com.example.video.VideoExportManager.enqueueExport(
            context = appContext,
            request = request
        ) { success, finalState ->
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    if (success && finalFile.exists() && finalFile.length() > 0L) {
                        try {
                            val startSample = historyCopy.firstOrNull()
                            val endSample = historyCopy.lastOrNull()
                            val chainageRangeSummary = if (startSample != null && endSample != null &&
                                startSample.chainageLabel != endSample.chainageLabel
                            ) {
                                "Video Chainage: ${startSample.chainageLabel} → ${endSample.chainageLabel} (${historyCopy.size} pts)"
                            } else if (startSample != null) {
                                "Video Chainage: ${startSample.chainageLabel} (${historyCopy.size} pts)"
                            } else null
                            val calDesc = _liveManualCalibration.value.formatExifSummary()
                            val videoDesc = listOfNotNull(
                                defaultSnapshot.projectProfile.customDescription.takeIf { it.isNotBlank() && !it.equals("None", ignoreCase = true) },
                                chainageRangeSummary,
                                calDesc
                            ).joinToString(" | ")
                            val record = com.example.data.PhotoRecordEntity(
                                filePath = finalFile.absolutePath,
                                fileName = fileName,
                                timestamp = defaultSnapshot.timestamp,
                                latitude = defaultSnapshot.location?.latitude ?: 0.0,
                                longitude = defaultSnapshot.location?.longitude ?: 0.0,
                                accuracy = defaultSnapshot.gpsAccuracy,
                                altitude = defaultSnapshot.location?.altitude ?: 0.0,
                                chainageMetres = defaultSnapshot.matchResult.chainage?.metres,
                                chainageLabel = defaultSnapshot.displayChainage,
                                chainageConfidence = defaultSnapshot.matchResult.confidence.name,
                                isManualChainage = defaultSnapshot.matchResult.isManual,
                                offsetMetres = defaultSnapshot.matchResult.offsetMetres.toFloat(),
                                highwayId = defaultSnapshot.projectProfile.highwayId,
                                packageSection = defaultSnapshot.projectProfile.packageSection,
                                roadSide = defaultSnapshot.projectProfile.roadSide.label,
                                lane = defaultSnapshot.projectProfile.lane,
                                activity = defaultSnapshot.projectProfile.activity,
                                subActivity = defaultSnapshot.projectProfile.subActivity,
                                customDescription = videoDesc,
                                inspectorName = defaultSnapshot.projectProfile.inspectorName,
                                formattedOverlayText = defaultSnapshot.projectProfile.buildHighwayText(defaultSnapshot.displayChainage)
                            )
                            photoRepository.insertRecord(record)
                        } catch (ignored: Exception) {}

                        val secText = String.format(java.util.Locale.US, "%.1fs", (finalState.elapsedMs / 1000.0).coerceAtLeast(0.1))
                        val savedPct = if (finalState.sourceSizeBytes > 0L && finalState.outputSizeBytes in 1 until finalState.sourceSizeBytes) {
                            (((finalState.sourceSizeBytes - finalState.outputSizeBytes).toDouble() / finalState.sourceSizeBytes.toDouble()) * 100.0).toInt()
                        } else {
                            0
                        }
                        val detailText = if (savedPct >= 5) {
                            "${finalState.method.displayLabel}, -$savedPct%, $secText"
                        } else {
                            "${finalState.method.displayLabel}, $secText"
                        }
                        withContext(Dispatchers.Main) {
                            showToast("Video saved ($detailText)", ToastType.SUCCESS)
                        }
                    } else {
                        try {
                            if (rawVideoFile.exists() && rawVideoFile.absolutePath != finalFile.absolutePath) {
                                rawVideoFile.delete()
                            }
                        } catch (ignored: Exception) {}
                        withContext(Dispatchers.Main) {
                            if (finalState.status == com.example.video.VideoExportStatus.CANCELLED) {
                                showToast("Video export cancelled.", ToastType.INFO)
                            } else {
                                showError(finalState.errorMessage ?: "Failed to save video: valid camera footage was not captured.")
                            }
                        }
                    }
                } finally {
                    _isExportingVideo.value = false
                }
            }
        }

        if (enqueued) {
            _isExportingVideo.value = true
        } else {
            showToast("Another video export is already in progress.", ToastType.INFO)
        }
    }

    /**
     * Exports an existing Gallery video losslessly to shared Movies/HighwayCamera using
     * Direct Stream Copy (zero re-encoding) without ever modifying or deleting the original file.
     */
    fun exportGalleryVideo(
        context: android.content.Context,
        videoRecord: com.example.data.PhotoRecordEntity
    ) {
        val appContext = context.applicationContext
        val sourceFile = java.io.File(videoRecord.filePath)
        if (!sourceFile.exists() || sourceFile.length() <= 0L) {
            showError("Original video file is missing or unavailable.")
            return
        }

        val exportStamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())
        val baseName = sourceFile.nameWithoutExtension.ifBlank { "CTECS_Video" }
        val exportFileName = "${baseName}_export_${exportStamp}.mp4"
        val exportDir = java.io.File(
            appContext.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: appContext.filesDir,
            "HighwayCamera/Exports"
        ).apply { mkdirs() }
        val destFile = java.io.File(exportDir, exportFileName)

        val request = com.example.video.VideoExportRequest(
            sourceFile = sourceFile,
            destinationFile = destFile,
            fileName = exportFileName,
            cropMode = com.example.model.CameraCropMode.FULL,
            hasRealtimeOverlay = true,
            requireOverlayBurnIn = false,
            deleteSourceAfterSuccess = false, // NEVER delete or modify gallery original!
            publishToMediaStore = true
        )

        val enqueued = com.example.video.VideoExportManager.enqueueExport(
            context = appContext,
            request = request
        ) { success, finalState ->
            viewModelScope.launch(Dispatchers.Main) {
                _isExportingVideo.value = false
                if (success) {
                    val secText = String.format(java.util.Locale.US, "%.1fs", (finalState.elapsedMs / 1000.0).coerceAtLeast(0.1))
                    showToast("Exported to Movies/HighwayCamera (${finalState.method.displayLabel}, $secText)", ToastType.SUCCESS)
                } else if (finalState.status == com.example.video.VideoExportStatus.CANCELLED) {
                    showToast("Video export cancelled.", ToastType.INFO)
                } else {
                    showError(finalState.errorMessage ?: "Video export failed.")
                }
            }
        }

        if (enqueued) {
            _isExportingVideo.value = true
            showToast("Exporting video in background...", ToastType.INFO)
        } else {
            showToast("A video export is already in progress.", ToastType.INFO)
        }
    }

    fun cancelVideoExport(context: android.content.Context) {
        com.example.video.VideoExportManager.cancelActiveExport(context.applicationContext)
    }

    fun resetAllSettings() {
        viewModelScope.launch {
            preferencesManager.resetAllSettings()
            _projectProfile.value = ProjectProfile()
            _homeScreensaverSettings.value = HomeScreensaverSettings()
            _navigationNotificationSettings.value = com.example.model.NavigationNotificationSettings()
            _widgetSettings.value = com.example.model.CtecsWidgetSettings()
            _kmStoneAlertSettings.value = com.example.model.KmStoneAlertSettings()
            _chainageAlarmSettings.value = com.example.model.ChainageAlarmSettings()
            CtecsNavigationTelemetryHub.sharedChainageAlarmEngine.reset()
            _manualChainage.value = null
            _manualChainageText.value = null
            _liveManualCalibration.value = com.example.model.ManualChainageCalibrationState()
            _manualCalibrationCommand.value = com.example.model.ManualChainageCalibrationState()
            _kmzCalibrationsMap.value = emptyMap()
            lastPersistedManualMetres = null
            lastPersistedManualCalibrated = false
            progressionTracker.resetManualProgressionSession()
            selectedAlignmentId.value = null
            _flashMode.value = com.example.model.CameraFlashMode.OFF
            _isFlashOn.value = false
            _isFrontCamera.value = false
            _captureMode.value = com.example.model.CaptureMode.PHOTO
            _currentZoomRatio.value = 1.0f
            _exposureCompensation.value = 0
            progressionTracker.clearManualSide()
            CtecsNavigationTelemetryHub.updateTelemetry(
                projectProfile = ProjectProfile(),
                screensaverSettings = HomeScreensaverSettings(),
                navigationNotificationSettings = com.example.model.NavigationNotificationSettings(),
                widgetSettings = com.example.model.CtecsWidgetSettings(),
                kmStoneAlertSettings = com.example.model.KmStoneAlertSettings(),
                chainageAlarmSettings = com.example.model.ChainageAlarmSettings(),
                is24HourFormat = false
            )
            com.example.widget.CtecsWidgetUpdater.cacheWidgetSettings(
                getApplication(),
                com.example.model.CtecsWidgetSettings()
            )
            com.example.widget.CtecsWidgetUpdater.updateAllWidgets(getApplication())
            _uiMessages.emit(UiMessage.Info("All settings reset to defaults"))
        }
    }

    fun resetOverlayDefaults() {
        val reset = OverlayConfig()
        _overlayConfig.value = reset
        viewModelScope.launch {
            preferencesManager.updateOverlayConfig(reset)
            _uiMessages.emit(UiMessage.Info("Reset to default overlay settings"))
        }
    }

    fun setCustomLogoImage(uri: Uri) {
        viewModelScope.launch {
            val savedPath = com.example.overlay.LogoProvider.saveCustomLogoToInternalStorage(getApplication(), uri)
            if (savedPath != null) {
                preferencesManager.editOverlayConfig { current ->
                    current.copy(
                        showLogo = true,
                        logoPreset = "custom",
                        logoUri = savedPath
                    )
                }
                _uiMessages.emit(UiMessage.Success("Custom logo image saved successfully"))
            } else {
                _uiMessages.emit(UiMessage.Error("Failed to import custom logo image"))
            }
        }
    }

    fun removeCustomLogo() {
        viewModelScope.launch {
            com.example.overlay.LogoProvider.clearCache()
            preferencesManager.editOverlayConfig { current ->
                current.copy(
                    logoPreset = "custom",
                    logoUri = null
                )
            }
            _uiMessages.emit(UiMessage.Info("Custom logo removed. Default CTECS logo restored."))
        }
    }

    private val _routeImportStatus = MutableStateFlow<String?>(null)
    val routeImportStatus: StateFlow<String?> = _routeImportStatus.asStateFlow()

    private val _routeImportError = MutableStateFlow<String?>(null)
    val routeImportError: StateFlow<String?> = _routeImportError.asStateFlow()

    private val _routeImportProgress = MutableStateFlow<RouteImportProgress?>(null)
    val routeImportProgress: StateFlow<RouteImportProgress?> = _routeImportProgress.asStateFlow()

    private val _unsupportedImportPrompt = MutableStateFlow<UnsupportedKmlRedirectRequest?>(null)
    val unsupportedImportPrompt: StateFlow<UnsupportedKmlRedirectRequest?> = _unsupportedImportPrompt.asStateFlow()

    private val _pendingConverterHandoff = MutableStateFlow<PendingConverterHandoff?>(null)
    val pendingConverterHandoff: StateFlow<PendingConverterHandoff?> = _pendingConverterHandoff.asStateFlow()

    private var activeRouteImportJob: Job? = null
    private val activeRouteImportCancelled = java.util.concurrent.atomic.AtomicBoolean(false)

    fun clearRouteImportMessages() {
        _routeImportStatus.value = null
        _routeImportError.value = null
    }

    fun cancelActiveRouteImport() {
        activeRouteImportCancelled.set(true)
        activeRouteImportJob?.cancel()
        activeRouteImportJob = null
        _routeImportProgress.value = null
        _isImportingRoute.value = false
        _routeImportStatus.value = null
        _routeImportError.value = null
        showToast("Import cancelled", ToastType.INFO)
    }

    fun dismissUnsupportedImportPrompt() {
        val current = _unsupportedImportPrompt.value
        _unsupportedImportPrompt.value = null
        if (current != null) {
            viewModelScope.launch(Dispatchers.IO) {
                routeRepository.cleanupPendingHandoffFile(current.stagedFile)
            }
        }
    }

    fun acceptConvertUnsupportedFile() {
        val current = _unsupportedImportPrompt.value ?: return
        _unsupportedImportPrompt.value = null
        _routeImportStatus.value = null
        _routeImportError.value = null
        _pendingConverterHandoff.value = PendingConverterHandoff(
            file = current.stagedFile,
            fileName = current.fileName
        )
        closeProjectDashboard()
        setTab(AppTab.HIGHWAY_TOOLS)
    }

    fun consumePendingConverterHandoff() {
        _pendingConverterHandoff.value = null
    }

    fun cleanupConverterHandoffFile(file: java.io.File?) {
        if (file == null) return
        viewModelScope.launch(Dispatchers.IO) {
            routeRepository.cleanupPendingHandoffFile(file)
        }
    }

    private suspend fun handleRouteImportFailure(
        throwable: Throwable?,
        failurePrefix: String,
        emitUiMessage: Boolean = false
    ) {
        when (throwable) {
            is com.example.parser.UnsupportedKmlRouteException -> {
                _routeImportStatus.value = null
                _routeImportError.value = null
                _unsupportedImportPrompt.value = UnsupportedKmlRedirectRequest(
                    fileName = throwable.originalFileName,
                    stagedFile = throwable.stagedFile,
                    report = throwable.report
                )
            }
            is kotlinx.coroutines.CancellationException -> {
                _routeImportStatus.value = null
                _routeImportError.value = null
            }
            else -> {
                val err = throwable?.message?.takeIf { it.isNotBlank() } ?: "Unable to process selected KML/KMZ file."
                _routeImportStatus.value = null
                _routeImportError.value = err
                if (emitUiMessage) {
                    _uiMessages.emit(UiMessage.Error("$failurePrefix: $err"))
                }
                showToast("$failurePrefix: $err", ToastType.ERROR)
            }
        }
    }

    fun importRoute(
        uri: Uri,
        displayName: String,
        onComplete: ((Result<RouteData>) -> Unit)? = null
    ) {
        if (_isImportingRoute.value) {
            showToast("Import already in progress...", ToastType.INFO)
            return
        }
        activeRouteImportCancelled.set(false)
        activeRouteImportJob = viewModelScope.launch {
            _isImportingRoute.value = true
            _routeImportError.value = null
            _routeImportStatus.value = "Importing & parsing $displayName..."
            _routeImportProgress.value = RouteImportProgress(displayName, "Reading file...", 5)
            try {
                val result = routeRepository.importRouteFromUri(
                    uri = uri,
                    displayName = displayName,
                    onProgress = { stage, pct ->
                        if (!activeRouteImportCancelled.get()) {
                            _routeImportProgress.value = RouteImportProgress(displayName, stage, pct)
                            _routeImportStatus.value = stage
                        }
                    },
                    isCancelled = { activeRouteImportCancelled.get() }
                )
                if (result.isSuccess) {
                    val data = result.getOrNull()
                    if (data != null) {
                        activeManagedProject.value?.let { proj ->
                            centralizedProjectRepository.attachRouteToProject(proj.id, data.id, setAsPrimary = true)
                            recalibrateProjectAsync(proj.id)
                        }
                    }
                    selectedAlignmentId.value = null
                    preferencesManager.updateSelectedAlignmentId(null)
                    lastCalculatedMatchResult = null
                    progressionTracker.resetChainageFilter()
                    if (_manualChainage.value != null || !_manualChainageText.value.isNullOrBlank() || _liveManualCalibration.value.isActive) {
                        val cleared = com.example.model.ManualChainageCalibrationState.inactive(_liveManualCalibration.value.mode)
                        _manualChainage.value = null
                        _manualChainageText.value = null
                        _liveManualCalibration.value = cleared
                        _manualCalibrationCommand.value = cleared
                        lastPersistedManualMetres = null
                        lastPersistedManualCalibrated = false
                        preferencesManager.updateManualChainageCalibration(cleared)
                    }
                    val rangeStr = if (data?.startChainage != null && data.endChainage != null) {
                        " • ${data.startChainage.format()} → ${data.endChainage.format()}"
                    } else ""
                    val msg = "Imported '${data?.fileName ?: displayName}' (${data?.markers?.size ?: 0} markers$rangeStr)"
                    _routeImportStatus.value = msg
                    _routeImportError.value = null
                    _uiMessages.emit(UiMessage.Success(msg))
                    showToast(msg, ToastType.SUCCESS)
                } else {
                    handleRouteImportFailure(result.exceptionOrNull(), "Import failed", emitUiMessage = true)
                }
                onComplete?.invoke(result)
            } catch (ce: kotlinx.coroutines.CancellationException) {
                handleRouteImportFailure(ce, "Import cancelled")
                onComplete?.invoke(Result.failure(ce))
            } finally {
                _routeImportProgress.value = null
                _isImportingRoute.value = false
                activeRouteImportJob = null
            }
        }
    }

    fun importRouteFromUrl(
        rawUrl: String,
        onComplete: ((Result<RouteData>) -> Unit)? = null
    ) {
        val trimmedUrl = rawUrl.trim()
        if (trimmedUrl.isEmpty()) {
            _routeImportError.value = "Please enter a Google My Maps or direct KML/KMZ URL."
            showToast("Please enter a valid KML or My Maps URL", ToastType.ERROR)
            return
        }
        if (_isImportingRoute.value) {
            showToast("Import already in progress...", ToastType.INFO)
            return
        }
        viewModelScope.launch {
            _isImportingRoute.value = true
            _routeImportError.value = null
            val isMyMaps = com.example.parser.KmlUrlImporter.isGoogleMyMapsUrl(trimmedUrl)
            _routeImportStatus.value = if (isMyMaps) {
                "Fetching Google My Maps KML/KMZ..."
            } else {
                "Downloading & parsing KML/KMZ URL..."
            }
            try {
                val result = routeRepository.importRouteFromUrl(trimmedUrl)
                if (result.isSuccess) {
                    val data = result.getOrNull()
                    if (data != null) {
                        activeManagedProject.value?.let { proj ->
                            centralizedProjectRepository.attachRouteToProject(
                                projectId = proj.id,
                                routeId = data.id,
                                setAsPrimary = true,
                                sourceUrl = trimmedUrl
                            )
                            recalibrateProjectAsync(proj.id)
                        }
                    }
                    selectedAlignmentId.value = null
                    lastCalculatedMatchResult = null
                    progressionTracker.resetChainageFilter()
                    if (_manualChainage.value != null || !_manualChainageText.value.isNullOrBlank() || _liveManualCalibration.value.isActive) {
                        val cleared = com.example.model.ManualChainageCalibrationState.inactive(_liveManualCalibration.value.mode)
                        _manualChainage.value = null
                        _manualChainageText.value = null
                        _liveManualCalibration.value = cleared
                        _manualCalibrationCommand.value = cleared
                        lastPersistedManualMetres = null
                        lastPersistedManualCalibrated = false
                        preferencesManager.updateManualChainageCalibration(cleared)
                    }
                    val rangeStr = if (data?.startChainage != null && data.endChainage != null) {
                        " • ${data.startChainage.format()} → ${data.endChainage.format()}"
                    } else ""
                    val msg = "Imported '${data?.name ?: data?.fileName ?: "URL Alignment"}' (${data?.markers?.size ?: 0} markers$rangeStr)"
                    _routeImportStatus.value = msg
                    _routeImportError.value = null
                    _uiMessages.emit(UiMessage.Success(msg))
                    showToast(msg, ToastType.SUCCESS)
                } else {
                    val err = result.exceptionOrNull()?.message ?: "Failed to import from URL"
                    _routeImportStatus.value = null
                    _routeImportError.value = err
                    _uiMessages.emit(UiMessage.Error("URL import failed: $err"))
                    showToast("URL import failed: $err", ToastType.ERROR)
                }
                onComplete?.invoke(result)
            } finally {
                _isImportingRoute.value = false
            }
        }
    }

    fun selectActiveRoute(id: String) {
        val locked = surveyManager.activeSession.value
        if (surveyManager.isSurveyProjectLocked() && locked?.lockedRouteId?.isNotBlank() == true && locked.lockedRouteId != id) {
            showToast("Stop & Save Survey before switching KMZ alignment", ToastType.WARNING)
            return
        }
        viewModelScope.launch {
            selectedAlignmentId.value = null
            preferencesManager.updateSelectedAlignmentId(null)
            lastCalculatedMatchResult = null
            progressionTracker.resetChainageFilter()
            routeRepository.setActiveRoute(id)
            activeManagedProject.value?.let { proj ->
                centralizedProjectRepository.attachRouteToProject(proj.id, id, setAsPrimary = true)
                recalibrateProjectAsync(proj.id)
            }
            _uiMessages.emit(UiMessage.Info("Active route updated"))
        }
    }

    fun deleteRoute(id: String) {
        if (surveyManager.isSurveyProjectLocked() && surveyManager.activeSession.value?.lockedRouteId == id) {
            showToast("Stop & Save Survey before removing the locked KMZ alignment", ToastType.WARNING)
            return
        }
        viewModelScope.launch {
            selectedAlignmentId.value = null
            preferencesManager.updateSelectedAlignmentId(null)
            lastCalculatedMatchResult = null
            progressionTracker.resetChainageFilter()
            val activeProjId = activeManagedProject.value?.id
            activeManagedProject.value?.let { proj ->
                centralizedProjectRepository.removeRouteFromProject(proj.id, id)
            }
            val stillUsedByOther = centralizedProjectRepository.projects.value.any { it.associatedRouteIds.contains(id) }
            if (!stillUsedByOther) {
                routeRepository.deleteRoute(id)
                offlineMapSyncManager.deleteProjectOfflineData(getApplication(), id)
            } else if (activeRouteData.value?.id == id) {
                val nextPrimary = activeManagedProject.value?.primaryRouteId
                if (nextPrimary != null) routeRepository.setActiveRoute(nextPrimary) else routeRepository.clearActiveRoute()
            }
            if (activeProjId != null) {
                recalibrateProjectAsync(activeProjId)
            }
            _routeImportStatus.value = null
            _routeImportError.value = null
            _uiMessages.emit(UiMessage.Info("Alignment removed"))
            showToast("Alignment removed", ToastType.INFO)
        }
    }

    fun deletePhoto(photo: PhotoRecordEntity) {
        deletePhotos(listOf(photo))
    }

    fun deletePhotos(photos: List<PhotoRecordEntity>) {
        val uniqueTargets = photos.distinctBy { if (it.id != 0L) "id:${it.id}" else "path:${it.filePath}" }
        val keys = uniqueTargets.map { if (it.id != 0L) "id:${it.id}" else "path:${it.filePath}" }
        val newTargets = uniqueTargets.filterIndexed { index, _ -> !inFlightDeleteKeys.contains(keys[index]) }
        if (newTargets.isEmpty()) return

        val newKeys = newTargets.map { if (it.id != 0L) "id:${it.id}" else "path:${it.filePath}" }
        inFlightDeleteKeys.addAll(newKeys)
        _isDeletingMedia.value = true

        viewModelScope.launch {
            try {
                val result = photoRepository.deleteMediaItems(newTargets)
                handleMediaDeleteResult(result)
            } catch (e: Exception) {
                val err = e.message ?: "Failed to delete media file"
                _uiMessages.emit(UiMessage.Error(err))
                showToast(err, ToastType.ERROR)
            } finally {
                if (_pendingMediaDeleteRequest.value == null) {
                    inFlightDeleteKeys.removeAll(newKeys.toSet())
                }
                _isDeletingMedia.value = false
            }
        }
    }

    fun onSystemDeleteApprovalResult(approved: Boolean) {
        val pending = _pendingMediaDeleteRequest.value ?: return
        _pendingMediaDeleteRequest.value = null
        val keys = pending.targetPhotos.map { if (it.id != 0L) "id:${it.id}" else "path:${it.filePath}" }.toSet()

        viewModelScope.launch {
            _isDeletingMedia.value = true
            try {
                if (!approved) {
                    photoRepository.cancelPendingDeletion(pending.targetPhotos)
                    clearLastCapturedIfDeleted(pending.alreadyDeletedPhotos)
                    val msg = if (pending.alreadyDeletedPhotos.isNotEmpty()) {
                        "Deleted ${pending.alreadyDeletedPhotos.size} item(s); ${pending.targetPhotos.size} cancelled (permission denied)"
                    } else {
                        "Deletion cancelled — device storage permission denied"
                    }
                    _uiMessages.emit(UiMessage.Error(msg))
                    showToast(msg, ToastType.ERROR)
                    if (pending.alreadyDeletedPhotos.isNotEmpty()) {
                        photoRepository.syncMediaFilesFromStorage()
                    }
                    return@launch
                }

                val result = photoRepository.completeApprovedDeletion(
                    targetPhotos = pending.targetPhotos,
                    pendingUris = pending.pendingUris,
                    alreadyDeletedPhotos = pending.alreadyDeletedPhotos,
                    alreadyDeletedPaths = pending.alreadyDeletedPaths
                )
                handleMediaDeleteResult(result)
            } catch (e: Exception) {
                val err = e.message ?: "Failed to complete media deletion"
                _uiMessages.emit(UiMessage.Error(err))
                showToast(err, ToastType.ERROR)
            } finally {
                inFlightDeleteKeys.removeAll(keys)
                _isDeletingMedia.value = false
            }
        }
    }

    private suspend fun handleMediaDeleteResult(result: MediaDeleteResult) {
        when (result) {
            is MediaDeleteResult.Success -> {
                clearLastCapturedIfDeleted(result.deletedPhotos)
                photoRepository.syncMediaFilesFromStorage()
                val msg = if (result.deletedPhotos.size == 1) {
                    val isVideo = result.deletedPhotos.first().fileName.endsWith(".mp4", ignoreCase = true)
                    if (isVideo) "Video deleted permanently" else "Photo deleted permanently"
                } else {
                    "Deleted ${result.deletedPhotos.size} media files permanently"
                }
                _uiMessages.emit(UiMessage.Success(msg))
                showToast(msg, ToastType.SUCCESS)
            }
            is MediaDeleteResult.RequiresSystemApproval -> {
                clearLastCapturedIfDeleted(result.alreadyDeletedPhotos)
                _pendingMediaDeleteRequest.value = PendingMediaDeleteRequest(
                    intentSender = result.intentSender,
                    targetPhotos = result.targetPhotos,
                    pendingUris = result.pendingUris,
                    alreadyDeletedPhotos = result.alreadyDeletedPhotos,
                    alreadyDeletedPaths = result.alreadyDeletedPaths
                )
            }
            is MediaDeleteResult.PartialFailure -> {
                clearLastCapturedIfDeleted(result.deletedPhotos)
                photoRepository.syncMediaFilesFromStorage()
                val firstErr = result.failedItems.firstOrNull()?.second ?: "permission denied"
                val msg = "Deleted ${result.deletedPhotos.size} item(s); ${result.failedItems.size} failed ($firstErr)"
                _uiMessages.emit(UiMessage.Error(msg))
                showToast(msg, ToastType.ERROR)
            }
            is MediaDeleteResult.Failure -> {
                _uiMessages.emit(UiMessage.Error(result.reason))
                showToast(result.reason, ToastType.ERROR)
            }
        }
    }

    private fun clearLastCapturedIfDeleted(deletedPhotos: List<PhotoRecordEntity>) {
        val current = _lastCapturedPhoto.value ?: return
        if (deletedPhotos.any { it.id == current.id || (it.filePath.isNotBlank() && it.filePath == current.filePath) }) {
            _lastCapturedPhoto.value = null
        }
    }

    fun syncGalleryMedia(onComplete: ((Int) -> Unit)? = null) {
        viewModelScope.launch {
            val count = photoRepository.syncMediaFilesFromStorage()
            onComplete?.invoke(count)
        }
    }

    private val photoSaveMutex = kotlinx.coroutines.sync.Mutex()

    /**
     * Ultra-fast non-blocking photo processing pipeline.
     *
     * - Uses the immutable [capturedSnapshot] taken at the exact shutter millisecond (or captures one immediately).
     * - Applies ONLY the active [com.example.model.CameraCropMode] (in FULL mode: ZERO pixels cropped and ZERO
     *   extra bitmap copies) strictly BEFORE existing [OverlayRenderer] timestamp/GPS/chainage/weather/EXIF burn-in.
     * - Releases shutter state rapidly while serializing background disk + MediaStore writes via [photoSaveMutex]
     *   so rapid back-to-back shots never freeze the preview or drop/corrupt photos.
     */
    fun setCapturing(capturing: Boolean) {
        _isCapturing.value = capturing
    }

    fun processCapture(bitmap: Bitmap, capturedSnapshot: CaptureSnapshot? = null) {
        val snapshot = capturedSnapshot ?: createCurrentSnapshot()
        val settingsNow = cameraSettings.value
        val activeLevel = _captureExposureNormalized.value
        val activeEvStops = _captureExposureEvStops.value
        val hwEvApplied = _captureExposureHardwareSupported.value

        // Keep shutter responsive for rapid consecutive shots while background encoding/saving finishes asynchronously
        _isCapturing.value = false

        viewModelScope.launch(Dispatchers.Default) {
            val intermediateBitmaps = mutableListOf<Bitmap>()
            try {
                // 1. Hardware-fallback exposure compensation (no-op when Auto or hardware EV already applied)
                val exposureProcessed = CameraBrightnessEngine.processCapturedPhotoForCaptureExposure(
                    source = bitmap,
                    normalizedLevel = activeLevel,
                    evStops = activeEvStops,
                    isAutoExposure = settingsNow.autoBrightnessEnabled,
                    hardwareEvApplied = hwEvApplied
                )
                if (exposureProcessed !== bitmap) intermediateBitmaps.add(exposureProcessed)

                // 2. Unified dynamic crop mode strictly BEFORE overlay rendering so stamps/EXIF stay 100% intact.
                //    In FULL mode this returns exposureProcessed directly with ZERO cropping and ZERO downscaling.
                val isLandscapeShot = if (exposureProcessed.width != exposureProcessed.height) {
                    exposureProcessed.width > exposureProcessed.height
                } else {
                    snapshot.deviceRotationDegrees == 90 || snapshot.deviceRotationDegrees == 270
                }
                val captureBitmap = com.example.camera.CameraOutputFormatEngine.applyCropModeToBitmap(
                    source = exposureProcessed,
                    cropMode = snapshot.cropMode,
                    isLandscape = isLandscapeShot,
                    landscapeFullTargetAspectRatio = if (isLandscapeShot) snapshot.landscapeFullTargetAspectRatio else null
                )
                if (captureBitmap !== exposureProcessed && captureBitmap !== bitmap) {
                    intermediateBitmaps.add(captureBitmap)
                }

                // 3. Serialize disk + MediaStore persistence off the UI thread while preserving 100% of
                //    existing timestamp, GPS, chainage, LHS/RHS, weather, watermark, logo, minimap & EXIF logic.
                val result = photoSaveMutex.withLock {
                    photoRepository.saveCapturedPhoto(captureBitmap, snapshot)
                }
                if (result.isSuccess) {
                    val record = result.getOrNull()
                    _lastCapturedPhoto.value = record
                    notifyPhotoAddedToGallery(record?.id)
                    // Reset 10-minute manual direction inactivity timer ONLY on successful photograph capture
                    CtecsNavigationTelemetryHub.sharedDirectionManager.onPhotoCaptured()
                    localUsageAnalytics.recordCameraCapture()
                    _uiMessages.emit(UiMessage.Success("Photo saved: ${record?.fileName}"))
                    com.example.voice.CtecsVoiceManager.speak(
                        context = getApplication(),
                        text = com.example.model.VoiceAnnouncementFormatter.formatCameraEvent("Photo saved"),
                        priority = com.example.model.VoicePriority.SURVEY_CAMERA,
                        sourceModule = "camera",
                        dedupKey = "camera_photo_saved",
                        cooldownMs = 2_000L,
                        replaceCategoryKey = "camera_status"
                    )
                } else {
                    val err = result.exceptionOrNull()?.message ?: "Save error"
                    _uiMessages.emit(UiMessage.Error("Failed to save: $err"))
                }
            } catch (e: Exception) {
                _uiMessages.emit(UiMessage.Error("Capture failed: ${e.message}"))
            } finally {
                intermediateBitmaps.forEach { bmp ->
                    if (bmp !== bitmap && !bmp.isRecycled) {
                        try { bmp.recycle() } catch (ignored: Throwable) {}
                    }
                }
                if (!bitmap.isRecycled) {
                    try { bitmap.recycle() } catch (ignored: Throwable) {}
                }
            }
        }
    }

    /**
     * Intelligent atomic Force Refresh All:
     * 1. Reloads saved calibration records and embedded KML/KMZ calibration metadata.
     * 2. Re-reads fresh GPS coordinates and validates freshness.
     * 3. Re-matches active highway route geometry and recalculates 2.5 km before/after boundaries.
     * 4. Re-resolves overlapping coverages, selects active calibration with forced first priority.
     * 5. Synchronises Camera, Photo/Video overlays, Survey, Mini-Maps, and telemetry atomically
     *    using a monotonic generation token so stale async updates can never overwrite newer results.
     * 6. Never restarts camera preview or interrupts active video/survey recording.
     */
    fun forceRefreshAll(sourceTag: String = "manual") {
        // Prevent repeated rapid taps from launching overlapping refresh operations
        val currentStatus = _smartRefreshStatus.value
        val nowMs = System.currentTimeMillis()
        if (currentStatus.isInProgress && (nowMs - currentStatus.updatedAtMs) in 0L..2_800L) {
            return
        }
        val genId = forceRefreshGeneration.incrementAndGet()
        _chainageCardRefreshState.value = ChainageCardRefreshState.REFRESHING
        _smartRefreshStatus.value = com.example.model.SmartRefreshStatus(
            stage = com.example.model.SmartRefreshStage.REFRESHING,
            detail = sourceTag,
            generationId = genId,
            updatedAtMs = nowMs,
            isInProgress = true
        )
        val previousReliable = lastCalculatedMatchResult ?: _autoMatchStateFlow.value.takeIf { it.chainage != null }

        homeChainageRefreshJob?.cancel()
        homeChainageRefreshJob = viewModelScope.launch(Dispatchers.Default) {
            try {
                if (forceRefreshGeneration.get() != genId) return@launch
                _smartRefreshStatus.value = com.example.model.SmartRefreshStatus(
                    stage = com.example.model.SmartRefreshStage.MATCHING_GPS,
                    generationId = genId,
                    updatedAtMs = System.currentTimeMillis(),
                    isInProgress = true
                )
                locationTracker.refreshGpsAsync(forceNewFix = true, timeoutMs = 2_500L)
                if (forceRefreshGeneration.get() != genId) return@launch

                val locState = locationTracker.locationState.value
                val gpsValidation = locationTracker.validateLocationState(locState)

                _smartRefreshStatus.value = com.example.model.SmartRefreshStatus(
                    stage = com.example.model.SmartRefreshStage.LOADING_SAVED_CALIBRATION,
                    generationId = genId,
                    updatedAtMs = System.currentTimeMillis(),
                    isInProgress = true
                )
                val routeOutcome = routeRepository.validateAndRefreshActiveRoute(forceRebuildCache = true)
                if (forceRefreshGeneration.get() != genId) return@launch

                val selAlignId = selectedAlignmentId.value
                val effectiveRoute = routeOutcome.route?.let { route ->
                    if (selAlignId != null && route.alignments.any { it.id == selAlignId }) {
                        route.copy(selectedAlignmentId = selAlignId)
                    } else {
                        route
                    }
                }

                if (effectiveRoute != null && effectiveRoute.embeddedCalibrations.isNotEmpty()) {
                    ingestEmbeddedCalibrationsFromRoute(effectiveRoute, forceReingest = true)
                }

                if (forceRefreshGeneration.get() != genId) return@launch

                if (effectiveRoute == null || !routeOutcome.isValidGeometry) {
                    _chainageCardRefreshState.value = ChainageCardRefreshState.WARNING
                    _smartRefreshStatus.value = com.example.model.SmartRefreshStatus(
                        stage = com.example.model.SmartRefreshStage.FAILED_RETAINED,
                        detail = "No active KMZ/KML route loaded",
                        generationId = genId,
                        updatedAtMs = System.currentTimeMillis(),
                        isInProgress = false
                    )
                    showToast("No active KMZ/KML route loaded", ToastType.WARNING)
                } else if (!gpsValidation.isValid || !gpsValidation.isFresh || locState.point == null) {
                    if (previousReliable?.chainage != null) {
                        val seq = nextAlignmentMatchSequence()
                        val retained = previousReliable.copy(
                            isUncertain = true,
                            isGpsStaleOrUnavailable = true,
                            gpsAvailabilityStatus = gpsValidation.reason,
                            statusMessage = "${gpsValidation.reason} – Retaining Last Valid Chainage",
                            lastReliableChainage = previousReliable.chainage
                        )
                        commitAutoMatchIfLatest(
                            sequence = seq,
                            result = retained,
                            route = effectiveRoute,
                            calibrations = _kmzCalibrationsMap.value
                        )
                    }
                    _chainageCardRefreshState.value = ChainageCardRefreshState.WARNING
                    _smartRefreshStatus.value = com.example.model.SmartRefreshStatus(
                        stage = com.example.model.SmartRefreshStage.FAILED_RETAINED,
                        detail = gpsValidation.reason,
                        generationId = genId,
                        updatedAtMs = System.currentTimeMillis(),
                        isInProgress = false
                    )
                    showToast("Refresh Failed – Previous Valid State Retained (${gpsValidation.reason})", ToastType.WARNING)
                } else {
                    _smartRefreshStatus.value = com.example.model.SmartRefreshStatus(
                        stage = com.example.model.SmartRefreshStage.APPLYING_CORRECTION,
                        generationId = genId,
                        updatedAtMs = System.currentTimeMillis(),
                        isInProgress = true
                    )
                    progressionTracker.resetAutoChainageFilterOnly()
                    ChainageMatcher.resetJumpValidationState()
                    stuckChainageMonitor.reset()
                    lastCalculatedMatchResult = null

                    val seq = nextAlignmentMatchSequence()
                    val refreshedMatch = computeAutoMatchForState(
                        loc = locState,
                        route = effectiveRoute,
                        calibrations = _kmzCalibrationsMap.value
                    )
                    if (forceRefreshGeneration.get() != genId) return@launch

                    _smartRefreshStatus.value = com.example.model.SmartRefreshStatus(
                        stage = com.example.model.SmartRefreshStage.SYNCHRONISING,
                        generationId = genId,
                        updatedAtMs = System.currentTimeMillis(),
                        isInProgress = true
                    )

                    if (refreshedMatch.confidence != com.example.model.MatchConfidence.NO_MATCH &&
                        refreshedMatch.chainage != null
                    ) {
                        commitAutoMatchIfLatest(
                            sequence = seq,
                            result = refreshedMatch,
                            route = effectiveRoute,
                            calibrations = _kmzCalibrationsMap.value
                        )
                        CtecsNavigationTelemetryHub.updateTelemetry(matchResult = liveMatchResult.value)
                        com.example.widget.CtecsWidgetUpdater.updateAllWidgets(getApplication())
                        _chainageCardRefreshState.value = ChainageCardRefreshState.SUCCESS
                        _smartRefreshStatus.value = com.example.model.SmartRefreshStatus(
                            stage = com.example.model.SmartRefreshStage.COMPLETED,
                            detail = liveMatchResult.value.displayChainage,
                            generationId = genId,
                            updatedAtMs = System.currentTimeMillis(),
                            isInProgress = false
                        )
                        showToast("Refresh Completed: ${liveMatchResult.value.displayChainage}", ToastType.SUCCESS)
                    } else {
                        if (previousReliable?.chainage != null) {
                            val retainedSeq = nextAlignmentMatchSequence()
                            val retained = previousReliable.copy(
                                isUncertain = true,
                                lastReliableChainage = previousReliable.chainage
                            )
                            commitAutoMatchIfLatest(
                                sequence = retainedSeq,
                                result = retained,
                                route = effectiveRoute,
                                calibrations = _kmzCalibrationsMap.value
                            )
                        }
                        _chainageCardRefreshState.value = ChainageCardRefreshState.WARNING
                        _smartRefreshStatus.value = com.example.model.SmartRefreshStatus(
                            stage = com.example.model.SmartRefreshStage.FAILED_RETAINED,
                            detail = "GPS off alignment",
                            generationId = genId,
                            updatedAtMs = System.currentTimeMillis(),
                            isInProgress = false
                        )
                        showToast("Refresh Failed – Previous Valid State Retained", ToastType.WARNING)
                    }
                }
            } catch (e: Exception) {
                if (forceRefreshGeneration.get() == genId) {
                    _chainageCardRefreshState.value = ChainageCardRefreshState.WARNING
                    _smartRefreshStatus.value = com.example.model.SmartRefreshStatus(
                        stage = com.example.model.SmartRefreshStage.FAILED_RETAINED,
                        detail = e.message.orEmpty(),
                        generationId = genId,
                        updatedAtMs = System.currentTimeMillis(),
                        isInProgress = false
                    )
                    showToast("Refresh Failed – Previous Valid State Retained", ToastType.WARNING)
                }
            } finally {
                kotlinx.coroutines.delay(1_800L)
                if (forceRefreshGeneration.get() == genId) {
                    _chainageCardRefreshState.value = ChainageCardRefreshState.IDLE
                    _smartRefreshStatus.value = _smartRefreshStatus.value.copy(
                        stage = com.example.model.SmartRefreshStage.IDLE,
                        isInProgress = false
                    )
                }
            }
        }
    }

    /**
     * Unified Home Page Swipe-Down Global Refresh:
     * Coordinates GPS, reverse-geocoded location name, dynamic chainage / KMZ / calibration,
     * live weather (bypassing caches), telemetry hub, and widgets with single in-flight locking,
     * monotonic generation checks, and non-blocking partial-failure resilience.
     */
    fun refreshHomeAll(sourceTag: String = "home_pull_to_refresh") {
        if (!homeGlobalRefreshInFlight.compareAndSet(false, true)) {
            return
        }
        homeGlobalRefreshResetJob?.cancel()
        val genId = homeGlobalRefreshGeneration.incrementAndGet()
        _homeGlobalRefreshState.value = com.example.model.HomeGlobalRefreshState(
            phase = com.example.model.HomeGlobalRefreshPhase.REFRESHING,
            statusLabel = "Refreshing Home…",
            detailLabel = "GPS, Chainage & Weather",
            generationId = genId,
            isInProgress = true
        )
        _chainageCardRefreshState.value = ChainageCardRefreshState.REFRESHING

        val previousReliable = lastCalculatedMatchResult ?: _autoMatchStateFlow.value.takeIf { it.chainage != null }

        homeGlobalRefreshJob = viewModelScope.launch(Dispatchers.Default) {
            var completedOutcome = com.example.model.HomeGlobalRefreshState(
                phase = com.example.model.HomeGlobalRefreshPhase.FAILED,
                statusLabel = "Refresh failed",
                detailLabel = "Previous valid data retained",
                generationId = genId,
                isInProgress = false,
                completedAtMs = System.currentTimeMillis()
            )
            try {
                kotlinx.coroutines.withTimeoutOrNull(14_000L) {
                    locationTracker.refreshGpsAsync(forceNewFix = true, timeoutMs = 2_500L)
                    val locState = locationTracker.locationState.value
                    val gpsValidation = locationTracker.validateLocationState(locState)
                    val gpsValidAndFresh = gpsValidation.isValid && gpsValidation.isFresh && locState.point != null
                    val liveValidPoint = locState.point?.takeIf { !(it.latitude == 0.0 && it.longitude == 0.0) }
                    val bestPoint = liveValidPoint ?: _lastValidLocation.value
                    val prevWeatherObs = weatherRepository.latestObservation.value

                    data class ChainageRefreshOutcome(
                        val hasRoute: Boolean,
                        val success: Boolean,
                        val detail: String = ""
                    )

                    data class WeatherRefreshOutcome(
                        val success: Boolean,
                        val stale: Boolean,
                        val reason: String = ""
                    )

                    kotlinx.coroutines.supervisorScope {
                        val locationNameDeferred = async(Dispatchers.IO) {
                            if (bestPoint == null) return@async null
                            try {
                                com.example.location.LocationNameResolver.invalidateCache()
                                val resolved = com.example.location.LocationNameResolver.resolveLocationName(
                                    context = getApplication(),
                                    latitude = bestPoint.latitude,
                                    longitude = bestPoint.longitude
                                )
                                if (resolved.isNotBlank()) {
                                    _currentLocationName.value = resolved
                                    preferencesManager.updateLastDetectedLocationName(resolved)
                                    weatherRepository.attachResolvedLocationName(resolved)
                                    resolved
                                } else null
                            } catch (_: Exception) {
                                null
                            }
                        }

                        val chainageDeferred = async(Dispatchers.Default) {
                            try {
                                val routeOutcome = routeRepository.validateAndRefreshActiveRoute(forceRebuildCache = true)
                                val selAlignId = selectedAlignmentId.value
                                val effectiveRoute = routeOutcome.route?.let { route ->
                                    if (selAlignId != null && route.alignments.any { it.id == selAlignId }) {
                                        route.copy(selectedAlignmentId = selAlignId)
                                    } else {
                                        route
                                    }
                                }
                                if (effectiveRoute != null && effectiveRoute.embeddedCalibrations.isNotEmpty()) {
                                    ingestEmbeddedCalibrationsFromRoute(effectiveRoute, forceReingest = true)
                                }

                                if (effectiveRoute == null || !routeOutcome.isValidGeometry) {
                                    CtecsNavigationTelemetryHub.updateTelemetry(matchResult = liveMatchResult.value)
                                    com.example.widget.CtecsWidgetUpdater.updateAllWidgets(getApplication())
                                    ChainageRefreshOutcome(hasRoute = false, success = true)
                                } else if (!gpsValidAndFresh || locState.point == null) {
                                    if (previousReliable?.chainage != null) {
                                        val seq = nextAlignmentMatchSequence()
                                        val retained = previousReliable.copy(
                                            isUncertain = true,
                                            isGpsStaleOrUnavailable = true,
                                            gpsAvailabilityStatus = gpsValidation.reason,
                                            statusMessage = "${gpsValidation.reason} – Retaining Last Valid Chainage",
                                            lastReliableChainage = previousReliable.chainage
                                        )
                                        commitAutoMatchIfLatest(
                                            sequence = seq,
                                            result = retained,
                                            route = effectiveRoute,
                                            calibrations = _kmzCalibrationsMap.value
                                        )
                                    }
                                    CtecsNavigationTelemetryHub.updateTelemetry(matchResult = liveMatchResult.value)
                                    com.example.widget.CtecsWidgetUpdater.updateAllWidgets(getApplication())
                                    ChainageRefreshOutcome(hasRoute = true, success = false, detail = gpsValidation.reason)
                                } else {
                                    progressionTracker.resetAutoChainageFilterOnly()
                                    ChainageMatcher.resetJumpValidationState()
                                    stuckChainageMonitor.reset()
                                    lastCalculatedMatchResult = null

                                    val seq = nextAlignmentMatchSequence()
                                    val refreshedMatch = computeAutoMatchForState(
                                        loc = locState,
                                        route = effectiveRoute,
                                        calibrations = _kmzCalibrationsMap.value
                                    )
                                    if (refreshedMatch.confidence != com.example.model.MatchConfidence.NO_MATCH &&
                                        refreshedMatch.chainage != null
                                    ) {
                                        commitAutoMatchIfLatest(
                                            sequence = seq,
                                            result = refreshedMatch,
                                            route = effectiveRoute,
                                            calibrations = _kmzCalibrationsMap.value
                                        )
                                        CtecsNavigationTelemetryHub.updateTelemetry(matchResult = liveMatchResult.value)
                                        com.example.widget.CtecsWidgetUpdater.updateAllWidgets(getApplication())
                                        ChainageRefreshOutcome(
                                            hasRoute = true,
                                            success = true,
                                            detail = liveMatchResult.value.displayChainage
                                        )
                                    } else {
                                        if (previousReliable?.chainage != null) {
                                            val retainedSeq = nextAlignmentMatchSequence()
                                            val retained = previousReliable.copy(
                                                isUncertain = true,
                                                lastReliableChainage = previousReliable.chainage
                                            )
                                            commitAutoMatchIfLatest(
                                                sequence = retainedSeq,
                                                result = retained,
                                                route = effectiveRoute,
                                                calibrations = _kmzCalibrationsMap.value
                                            )
                                        }
                                        CtecsNavigationTelemetryHub.updateTelemetry(matchResult = liveMatchResult.value)
                                        com.example.widget.CtecsWidgetUpdater.updateAllWidgets(getApplication())
                                        ChainageRefreshOutcome(hasRoute = true, success = false, detail = "Off alignment")
                                    }
                                }
                            } catch (_: Exception) {
                                ChainageRefreshOutcome(hasRoute = activeRouteData.value != null, success = false, detail = "Chainage error")
                            }
                        }

                        val weatherDeferred = async(Dispatchers.IO) {
                            if (bestPoint == null) {
                                return@async WeatherRefreshOutcome(success = false, stale = true, reason = "Waiting for GPS")
                            }
                            try {
                                val movedToNewLocality = prevWeatherObs != null &&
                                    com.example.geo.GeoUtils.distanceMetres(
                                        com.example.model.GeoPoint(prevWeatherObs.latitude, prevWeatherObs.longitude),
                                        bestPoint
                                    ) >= com.example.weather.SharedWeatherRepository.MIN_REFETCH_DISTANCE_M
                                val candidateLoc = _currentLocationName.value.ifBlank {
                                    if (movedToNewLocality) "" else overlayConfig.value.lastDetectedLocationName
                                }
                                val ttlMs = weatherIntelligenceSettings.value.autoRefreshIntervalMinutes.toLong() * 60_000L
                                val updated = weatherRepository.refreshForLocation(
                                    point = bestPoint,
                                    resolvedLocationName = candidateLoc,
                                    forceRefresh = true,
                                    cacheTtlMs = ttlMs
                                )
                                val uiState = weatherRepository.weatherUiState.value
                                val isFreshSuccess = updated != null &&
                                    uiState is com.example.model.WeatherUiState.Available &&
                                    !uiState.isCachedOrStale &&
                                    uiState.refreshErrorMessage.isNullOrBlank()
                                if (isFreshSuccess) {
                                    val bundle = weatherRepository.forecastBundle.value
                                    if (bundle != null && bundle.fetchedAtMs >= updated!!.fetchedAtMs) {
                                        preferencesManager.saveCachedWeatherForecastBundle(bundle)
                                        val alerts = weatherAlertNotifier.evaluateActionableAlerts(
                                            bundle = bundle,
                                            settings = weatherIntelligenceSettings.value,
                                            assessments = highwayWorkAssessments.value
                                        )
                                        weatherAlertNotifier.dispatchSystemNotifications(getApplication(), alerts)
                                    } else if (updated != null) {
                                        preferencesManager.saveCachedWeatherObservation(updated)
                                    }
                                    WeatherRefreshOutcome(success = true, stale = false)
                                } else {
                                    WeatherRefreshOutcome(
                                        success = false,
                                        stale = true,
                                        reason = (uiState as? com.example.model.WeatherUiState.Available)?.refreshErrorMessage
                                            ?: "Weather unavailable"
                                    )
                                }
                            } catch (_: Exception) {
                                WeatherRefreshOutcome(success = false, stale = true, reason = "Weather failed")
                            }
                        }

                        val resolvedLocationName = locationNameDeferred.await()
                        val chainageOutcome = chainageDeferred.await()
                        val weatherOutcome = weatherDeferred.await()
                        if (!resolvedLocationName.isNullOrBlank()) {
                            weatherRepository.attachResolvedLocationName(resolvedLocationName)
                        }

                        val locNameOk = !resolvedLocationName.isNullOrBlank()
                        val phase: com.example.model.HomeGlobalRefreshPhase
                        val statusLabel: String
                        val detailLabel: String

                        when {
                            bestPoint == null && !weatherOutcome.success -> {
                                phase = com.example.model.HomeGlobalRefreshPhase.FAILED
                                statusLabel = "Waiting for GPS"
                                detailLabel = "Cached values retained"
                            }
                            !weatherOutcome.success && chainageOutcome.hasRoute && !chainageOutcome.success -> {
                                phase = com.example.model.HomeGlobalRefreshPhase.FAILED
                                statusLabel = "Refresh failed"
                                detailLabel = "Previous data retained"
                            }
                            !weatherOutcome.success -> {
                                phase = com.example.model.HomeGlobalRefreshPhase.PARTIAL_FAILURE
                                statusLabel = "Weather stale"
                                detailLabel = if (chainageOutcome.hasRoute && chainageOutcome.success) {
                                    "GPS & Chainage updated"
                                } else {
                                    "Retained cached weather"
                                }
                            }
                            chainageOutcome.hasRoute && !chainageOutcome.success -> {
                                phase = com.example.model.HomeGlobalRefreshPhase.PARTIAL_FAILURE
                                statusLabel = "GPS weak"
                                detailLabel = "Weather updated • Chainage retained"
                            }
                            else -> {
                                phase = com.example.model.HomeGlobalRefreshPhase.COMPLETED
                                statusLabel = "Updated"
                                detailLabel = chainageOutcome.detail
                                    .ifBlank { resolvedLocationName.orEmpty() }
                                    .ifBlank { "GPS & Weather fresh" }
                            }
                        }

                        completedOutcome = com.example.model.HomeGlobalRefreshState(
                            phase = phase,
                            statusLabel = statusLabel,
                            detailLabel = detailLabel,
                            generationId = genId,
                            gpsRefreshed = bestPoint != null,
                            locationNameRefreshed = locNameOk,
                            chainageRefreshed = chainageOutcome.success,
                            weatherRefreshed = weatherOutcome.success,
                            isWeatherStaleOrFailed = weatherOutcome.stale,
                            isInProgress = false,
                            completedAtMs = System.currentTimeMillis()
                        )
                    }
                } ?: run {
                    completedOutcome = com.example.model.HomeGlobalRefreshState(
                        phase = com.example.model.HomeGlobalRefreshPhase.PARTIAL_FAILURE,
                        statusLabel = "Refresh timed out",
                        detailLabel = "Retained available data",
                        generationId = genId,
                        isInProgress = false,
                        completedAtMs = System.currentTimeMillis()
                    )
                }
            } catch (_: Exception) {
                completedOutcome = com.example.model.HomeGlobalRefreshState(
                    phase = com.example.model.HomeGlobalRefreshPhase.FAILED,
                    statusLabel = "Refresh failed",
                    detailLabel = "Previous valid data retained",
                    generationId = genId,
                    isInProgress = false,
                    completedAtMs = System.currentTimeMillis()
                )
            } finally {
                _chainageCardRefreshState.value = ChainageCardRefreshState.IDLE
                _homeGlobalRefreshState.value = completedOutcome
                homeGlobalRefreshInFlight.set(false)

                val dwellMs = if (completedOutcome.phase == com.example.model.HomeGlobalRefreshPhase.COMPLETED) {
                    1_100L
                } else {
                    1_900L
                }
                homeGlobalRefreshResetJob = viewModelScope.launch {
                    kotlinx.coroutines.delay(dwellMs)
                    if (homeGlobalRefreshGeneration.get() == genId) {
                        _homeGlobalRefreshState.value = com.example.model.HomeGlobalRefreshState()
                    }
                }
            }
        }
    }

    fun triggerHomeChainageForceRefresh() {
        forceRefreshAll("home_card")
    }

    fun refreshLocation() {
        locationTracker.forceRefreshLocation()
        forceRefreshAll("location_refresh")
    }

    // Injection for testing location
    fun simulateGps(lat: Double, lng: Double, accuracy: Float = 3.2f) {
        locationTracker.injectLocation(lat, lng, accuracy)
    }

    fun startLocation() {
        isAppForegrounded = true
        locationTracker.startTracking()
        if (!_isScreensaverScreenOff.value && !_isScreensaverAodActive.value && shouldRunCompassForCurrentTab()) {
            compassTracker.startTracking()
        } else {
            compassTracker.stopTracking()
        }
        syncBackgroundNavigationService()
    }

    fun stopLocation() {
        isAppForegrounded = false
        locationTracker.stopTracking()
        compassTracker.stopTracking()
    }

    fun stopLocationIfIdle() {
        isAppForegrounded = false
        val hasRoute = activeRouteData.value != null
        val bgServiceActive = CtecsNavigationTelemetryHub.isServiceRunning.value ||
            CtecsNavigationTelemetryHub.isKmStoneServiceRunning.value ||
            _navigationNotificationSettings.value.enabled ||
            com.example.navigation.KmStoneMonitoringForegroundService.shouldServiceStayActive(
                kmStoneSettings = _kmStoneAlertSettings.value,
                chainageAlarmSettings = _chainageAlarmSettings.value,
                hasActiveRoute = hasRoute
            )
        if (!bgServiceActive) {
            locationTracker.stopTracking()
        }
        compassTracker.stopTracking()
    }

    fun showInfo(message: String) {
        showToast(message, ToastType.INFO)
        viewModelScope.launch {
            _uiMessages.emit(UiMessage.Info(message))
        }
    }

    fun showError(message: String) {
        showToast(message, ToastType.ERROR)
        viewModelScope.launch {
            _uiMessages.emit(UiMessage.Error(message))
        }
    }

    // ====================================================
    // SETTINGS BACKUP & RESTORE
    // ====================================================
    private val _backupHistory = MutableStateFlow<List<BackupHistoryItem>>(emptyList())
    val backupHistory: StateFlow<List<BackupHistoryItem>> = _backupHistory.asStateFlow()

    private val _isBackupBusy = MutableStateFlow(false)
    val isBackupBusy: StateFlow<Boolean> = _isBackupBusy.asStateFlow()

    private val _backupProgress = MutableStateFlow(0f)
    val backupProgress: StateFlow<Float> = _backupProgress.asStateFlow()

    private val _backupProgressMessage = MutableStateFlow<String?>(null)
    val backupProgressMessage: StateFlow<String?> = _backupProgressMessage.asStateFlow()

    private val _lastBackupExportResult = MutableStateFlow<BackupExportResult?>(null)
    val lastBackupExportResult: StateFlow<BackupExportResult?> = _lastBackupExportResult.asStateFlow()

    private val _pendingBackupPreview = MutableStateFlow<BackupPreviewInfo?>(null)
    val pendingBackupPreview: StateFlow<BackupPreviewInfo?> = _pendingBackupPreview.asStateFlow()

    private val _lastRestoreReport = MutableStateFlow<BackupRestoreReport?>(null)
    val lastRestoreReport: StateFlow<BackupRestoreReport?> = _lastRestoreReport.asStateFlow()

    fun refreshBackupHistory() {
        viewModelScope.launch {
            _backupHistory.value = settingsBackupManager.listBackupHistory()
        }
    }

    fun exportSettingsBackup(destinationUri: Uri? = null) {
        if (_isBackupBusy.value) return
        viewModelScope.launch {
            _isBackupBusy.value = true
            _backupProgress.value = 0.05f
            _backupProgressMessage.value = "Preparing backup..."
            try {
                val result = settingsBackupManager.exportBackup(
                    destinationUri = destinationUri,
                    onProgress = { fraction, msg ->
                        _backupProgress.value = fraction
                        _backupProgressMessage.value = msg
                    }
                )
                _lastBackupExportResult.value = result
                _backupHistory.value = settingsBackupManager.listBackupHistory()
                if (result.success) {
                    val msg = "Backup exported: ${result.fileName} (${result.totalSettingsCount} settings)"
                    showToast(msg, ToastType.SUCCESS)
                    _uiMessages.emit(UiMessage.Success(msg))
                } else {
                    val err = result.errorMessage ?: "Backup export failed"
                    showToast(err, ToastType.ERROR)
                    _uiMessages.emit(UiMessage.Error(err))
                }
            } finally {
                _isBackupBusy.value = false
                _backupProgress.value = 0f
                _backupProgressMessage.value = null
            }
        }
    }

    fun inspectBackupUriForRestore(uri: Uri) {
        if (_isBackupBusy.value) return
        viewModelScope.launch {
            _isBackupBusy.value = true
            _backupProgress.value = 0.4f
            _backupProgressMessage.value = "Validating backup checksums & manifest..."
            try {
                val preview = settingsBackupManager.inspectBackupUri(uri)
                _pendingBackupPreview.value = preview
                if (!preview.isRestorable) {
                    showToast(preview.validationMessage, ToastType.ERROR)
                }
            } finally {
                _isBackupBusy.value = false
                _backupProgress.value = 0f
                _backupProgressMessage.value = null
            }
        }
    }

    fun inspectHistoryItemForRestore(item: BackupHistoryItem) {
        if (_isBackupBusy.value) return
        viewModelScope.launch {
            _isBackupBusy.value = true
            _backupProgress.value = 0.4f
            _backupProgressMessage.value = "Validating backup archive..."
            try {
                val preview = settingsBackupManager.inspectBackupFile(java.io.File(item.filePath))
                _pendingBackupPreview.value = preview
                if (!preview.isRestorable) {
                    showToast(preview.validationMessage, ToastType.ERROR)
                }
            } finally {
                _isBackupBusy.value = false
                _backupProgress.value = 0f
                _backupProgressMessage.value = null
            }
        }
    }

    fun dismissBackupPreview() {
        _pendingBackupPreview.value = null
    }

    fun dismissRestoreReport() {
        _lastRestoreReport.value = null
    }

    fun confirmRestoreFromPreview(
        mode: RestoreMode,
        selectedCategories: Set<BackupCategory>
    ) {
        val preview = _pendingBackupPreview.value ?: return
        if (_isBackupBusy.value) return
        viewModelScope.launch {
            _isBackupBusy.value = true
            _backupProgress.value = 0.2f
            _backupProgressMessage.value = "Creating safety snapshot & restoring settings..."
            try {
                val report = settingsBackupManager.restoreFromPreview(
                    preview = preview,
                    mode = mode,
                    selectedCategories = selectedCategories
                )
                _pendingBackupPreview.value = null
                _lastRestoreReport.value = report
                if (report.success) {
                    val refreshedLoc = overlayConfig.value.lastDetectedLocationName
                    if (refreshedLoc.isNotBlank()) {
                        _currentLocationName.value = refreshedLoc
                    }
                    _backupHistory.value = settingsBackupManager.listBackupHistory()
                    val msg = "Restored ${report.restoredSettingsCount} settings across ${report.restoredCategories.size} categories"
                    showToast(msg, ToastType.SUCCESS)
                    _uiMessages.emit(UiMessage.Success(msg))
                } else {
                    val msg = report.errorMessage ?: "Restore failed"
                    showToast(msg, ToastType.ERROR)
                    _uiMessages.emit(UiMessage.Error(msg))
                }
            } finally {
                _isBackupBusy.value = false
                _backupProgress.value = 0f
                _backupProgressMessage.value = null
            }
        }
    }

    fun deleteBackupHistoryItem(item: BackupHistoryItem) {
        viewModelScope.launch {
            val deleted = settingsBackupManager.deleteBackupFile(item.filePath)
            _backupHistory.value = settingsBackupManager.listBackupHistory()
            if (deleted) {
                showToast("Deleted backup ${item.fileName}", ToastType.INFO)
            } else {
                showToast("Unable to delete backup file", ToastType.WARNING)
            }
        }
    }

    fun getShareBackupUri(item: BackupHistoryItem): Uri? {
        return settingsBackupManager.getShareUriForBackup(item.filePath)
    }

    // ====================================================
    // UNIFIED AUTOMATIC BACKUP, CLOUD STORAGE & RECOVERY
    // ====================================================
    val unifiedBackupConfig: StateFlow<com.example.backup.unified.BackupScheduleConfig> =
        unifiedBackupCoordinator.configStore.config
    val unifiedBackupLogs: StateFlow<List<com.example.backup.unified.BackupOperationLogEntry>> =
        unifiedBackupCoordinator.configStore.logs
    val unifiedLastBackupEpochMs: StateFlow<Long> =
        unifiedBackupCoordinator.configStore.lastSuccessEpochMs
    val unifiedLastBackupSizeBytes: StateFlow<Long> =
        unifiedBackupCoordinator.configStore.lastSuccessSizeBytes
    val unifiedNextScheduledEpochMs: StateFlow<Long> =
        unifiedBackupCoordinator.configStore.nextScheduledEpochMs
    val unifiedLastStatusMessage: StateFlow<String> =
        unifiedBackupCoordinator.configStore.lastStatusMessage

    private val _unifiedBackupProgress = MutableStateFlow(com.example.backup.unified.UnifiedBackupProgress())
    val unifiedBackupProgress: StateFlow<com.example.backup.unified.UnifiedBackupProgress> =
        _unifiedBackupProgress.asStateFlow()

    private val _unifiedSnapshots = MutableStateFlow<List<com.example.backup.unified.BackupSnapshotSummary>>(emptyList())
    val unifiedSnapshots: StateFlow<List<com.example.backup.unified.BackupSnapshotSummary>> =
        _unifiedSnapshots.asStateFlow()

    private val _lastUnifiedBackupResult = MutableStateFlow<com.example.backup.unified.UnifiedBackupResult?>(null)
    val lastUnifiedBackupResult: StateFlow<com.example.backup.unified.UnifiedBackupResult?> =
        _lastUnifiedBackupResult.asStateFlow()

    private val _lastUnifiedRestoreReport = MutableStateFlow<com.example.backup.unified.UnifiedRestoreReport?>(null)
    val lastUnifiedRestoreReport: StateFlow<com.example.backup.unified.UnifiedRestoreReport?> =
        _lastUnifiedRestoreReport.asStateFlow()

    private val _freshInstallRecoveryOffer = MutableStateFlow<com.example.backup.unified.FreshInstallRecoveryOffer?>(null)
    val freshInstallRecoveryOffer: StateFlow<com.example.backup.unified.FreshInstallRecoveryOffer?> =
        _freshInstallRecoveryOffer.asStateFlow()

    fun refreshUnifiedBackupState() {
        viewModelScope.launch {
            _unifiedSnapshots.value = unifiedBackupCoordinator.listAllSnapshots()
        }
    }

    fun checkForFreshInstallRecoveryOnLaunch() {
        viewModelScope.launch {
            val offer = freshInstallRecoveryManager.checkForFreshInstallRecovery()
            if (offer != null) {
                _freshInstallRecoveryOffer.value = offer
            }
        }
    }

    fun dismissFreshInstallRecovery() {
        freshInstallRecoveryManager.dismissAndStartFresh()
        _freshInstallRecoveryOffer.value = null
    }

    fun restoreFromFreshInstallOffer(
        snapshot: com.example.backup.unified.BackupSnapshotSummary,
        selection: com.example.backup.unified.UnifiedRestoreSelection = com.example.backup.unified.UnifiedRestoreSelection(restoreAll = true),
        encryptionPassword: String? = null
    ) {
        if (_unifiedBackupProgress.value.isRunning) return
        viewModelScope.launch {
            val report = freshInstallRecoveryManager.restoreFromOffer(
                snapshot = snapshot,
                selection = selection,
                encryptionPassword = encryptionPassword,
                onProgress = { _unifiedBackupProgress.value = it }
            )
            _lastUnifiedRestoreReport.value = report
            if (report.success) {
                _freshInstallRecoveryOffer.value = null
                refreshUnifiedBackupState()
                showToast("Restored ${report.restoredProjectIds.size} project(s) & ${report.restoredGalleryCount} media", ToastType.SUCCESS)
            } else {
                showToast(report.errorMessage ?: "Restore failed", ToastType.ERROR)
            }
        }
    }

    fun updateUnifiedBackupConfig(
        transform: (com.example.backup.unified.BackupScheduleConfig) -> com.example.backup.unified.BackupScheduleConfig
    ) {
        val updated = unifiedBackupCoordinator.configStore.updateConfig(transform)
        com.example.backup.unified.BackupWorkScheduler.syncSchedule(
            context = getApplication(),
            config = updated,
            configStore = unifiedBackupCoordinator.configStore
        )
    }

    fun setLocalBackupSafFolder(treeUri: Uri, displayPath: String) {
        updateUnifiedBackupConfig {
            it.copy(
                localFolderUri = treeUri.toString(),
                localFolderDisplayPath = displayPath.ifBlank { "Custom Folder" }
            )
        }
        refreshUnifiedBackupState()
        showToast("Backup folder updated", ToastType.SETTINGS_SAVED)
    }

    fun runUnifiedBackupNow(
        forceFullSnapshot: Boolean = false,
        encryptionPassword: String? = null
    ) {
        if (_unifiedBackupProgress.value.isRunning) return
        viewModelScope.launch {
            val res = unifiedBackupCoordinator.runBackupNow(
                forceFullSnapshot = forceFullSnapshot,
                encryptionPassword = encryptionPassword,
                onProgress = { _unifiedBackupProgress.value = it }
            )
            _lastUnifiedBackupResult.value = res
            refreshUnifiedBackupState()
            if (res.success) {
                showToast("Local backup verified & saved", ToastType.SUCCESS)
            } else {
                showToast(res.errorMessage ?: "Backup failed", ToastType.ERROR)
            }
        }
    }

    fun restoreUnifiedSnapshot(
        snapshot: com.example.backup.unified.BackupSnapshotSummary,
        selection: com.example.backup.unified.UnifiedRestoreSelection = com.example.backup.unified.UnifiedRestoreSelection(restoreAll = true),
        encryptionPassword: String? = null
    ) {
        if (_unifiedBackupProgress.value.isRunning) return
        viewModelScope.launch {
            val report = unifiedBackupCoordinator.restoreSnapshot(
                summary = snapshot,
                selection = selection,
                encryptionPassword = encryptionPassword,
                onProgress = { _unifiedBackupProgress.value = it }
            )
            _lastUnifiedRestoreReport.value = report
            refreshUnifiedBackupState()
            if (report.success) {
                showToast("Restored ${report.restoredProjectIds.size} project(s) & ${report.restoredGalleryCount} media", ToastType.SUCCESS)
            } else {
                showToast(report.errorMessage ?: "Restore failed", ToastType.ERROR)
            }
        }
    }

    fun deleteUnifiedSnapshot(snapshot: com.example.backup.unified.BackupSnapshotSummary) {
        viewModelScope.launch {
            val deleted = unifiedBackupCoordinator.deleteSnapshot(snapshot)
            refreshUnifiedBackupState()
            if (deleted) {
                showToast("Backup removed", ToastType.INFO)
            } else {
                showToast("Unable to delete backup", ToastType.WARNING)
            }
        }
    }

    fun clearLastUnifiedRestoreReport() {
        _lastUnifiedRestoreReport.value = null
    }

    // ====================================================
    // CENTRALIZED PROJECT MANAGEMENT & PACKAGE BACKUP/RESTORE
    // ====================================================
    private val _isProjectBackupBusy = MutableStateFlow(false)
    val isProjectBackupBusy: StateFlow<Boolean> = _isProjectBackupBusy.asStateFlow()

    private val _projectBackupProgress = MutableStateFlow(0f)
    val projectBackupProgress: StateFlow<Float> = _projectBackupProgress.asStateFlow()

    private val _projectBackupStatusMessage = MutableStateFlow<String?>(null)
    val projectBackupStatusMessage: StateFlow<String?> = _projectBackupStatusMessage.asStateFlow()

    private val _lastProjectExportReport = MutableStateFlow<com.example.backup.ProjectExportReport?>(null)
    val lastProjectExportReport: StateFlow<com.example.backup.ProjectExportReport?> = _lastProjectExportReport.asStateFlow()

    private val _pendingProjectImportPreview = MutableStateFlow<com.example.backup.ProjectImportPreview?>(null)
    val pendingProjectImportPreview: StateFlow<com.example.backup.ProjectImportPreview?> = _pendingProjectImportPreview.asStateFlow()

    private val _lastProjectImportReport = MutableStateFlow<com.example.backup.ProjectImportReport?>(null)
    val lastProjectImportReport: StateFlow<com.example.backup.ProjectImportReport?> = _lastProjectImportReport.asStateFlow()

    fun openProjectManagement(
        projectId: String? = null,
        section: com.example.model.ProjectDashboardSection? = null
    ) {
        _selectedProjectDashboardId.value = projectId
        _selectedProjectDashboardSection.value = if (projectId != null) section else null
        setTab(AppTab.PROJECTS)
    }

    fun openProjectDashboard(
        projectId: String,
        section: com.example.model.ProjectDashboardSection? = null
    ) {
        _selectedProjectDashboardId.value = projectId
        _selectedProjectDashboardSection.value = section
    }

    fun selectProjectDashboardSection(section: com.example.model.ProjectDashboardSection?) {
        _selectedProjectDashboardSection.value = section
    }

    fun closeProjectDashboard() {
        _selectedProjectDashboardSection.value = null
        _selectedProjectDashboardId.value = null
    }

    fun getRoutesForProject(
        project: com.example.model.ManagedProject,
        all: List<RouteEntity> = allRoutes.value
    ): List<RouteEntity> {
        val allowed = project.associatedRouteIds.toSet()
        return all.filter { it.id in allowed }
            .sortedWith(compareByDescending<RouteEntity> { it.id == project.primaryRouteId }.thenByDescending { it.importedAt })
    }

    private val projectRecalibrationMutex = kotlinx.coroutines.sync.Mutex()

    private fun syncActiveProjectCalibrations(calibrations: Map<String, KmzManualCalibration>) {
        val active = activeManagedProject.value ?: return
        centralizedProjectRepository.updateCalibrations(active.id, calibrations)
        recalibrateProjectAsync(active.id)
    }

    /**
     * Triggers an automatic background rebuild of consolidated project-wide calibration data
     * across ALL KMZ/KML files attached to [projectId].
     */
    fun recalibrateProjectAsync(projectId: String) {
        viewModelScope.launch {
            recalibrateProject(projectId)
        }
    }

    /**
     * Rebuilds and persists the consolidated project-wide calibration dataset from ALL
     * KMZ/KML files attached to [projectId] (Primary, Centreline, Secondary, and Parallel).
     * Never modifies original KMZ/KML files or mixes calibration data across projects.
     */
    suspend fun recalibrateProject(projectId: String): com.example.model.ProjectCalibrationSnapshot? =
        projectRecalibrationMutex.withLock {
            val initialProject = centralizedProjectRepository.getProjectById(projectId) ?: return@withLock null
            // Surface Updating status immediately while collecting across project files
            val updatingSnapshot = (initialProject.projectCalibration ?: com.example.model.ProjectCalibrationSnapshot(
                projectId = initialProject.id,
                fileCount = initialProject.associatedRouteIds.size
            )).copy(
                status = com.example.model.ProjectCalibrationStatus.UPDATING,
                fileCount = initialProject.associatedRouteIds.size
            )
            centralizedProjectRepository.updateProjectCalibration(projectId, updatingSnapshot)

            val loadedRoutes = kotlinx.coroutines.withContext(Dispatchers.IO) {
                val currentActive = activeRouteData.value
                initialProject.associatedRouteIds.distinct().mapNotNull { routeId ->
                    if (currentActive != null && currentActive.id == routeId) {
                        currentActive
                    } else {
                        routeRepository.loadRouteDataPreview(routeId)
                    }
                }
            }

            // Re-read latest project state after IO parse in case metadata changed concurrently
            val latestProject = centralizedProjectRepository.getProjectById(projectId) ?: initialProject
            val snapshot = com.example.geo.ProjectCalibrationConsolidator.consolidate(
                project = latestProject,
                attachedRoutes = loadedRoutes,
                existingCalibrations = latestProject.calibrations
            )

            // Preserve original source records (including any conflicted entries) inside project.calibrations
            // while ensuring stale records from deleted/replaced files are dropped and zero duplicates remain.
            val allowedRouteIds = latestProject.associatedRouteIds.toSet()
            val preservedCalibrations = linkedMapOf<String, KmzManualCalibration>()
            latestProject.calibrations.forEach { (k, v) ->
                if (v.routeId in allowedRouteIds && v.id in snapshot.conflictingCalibrationIds) {
                    preservedCalibrations[k] = v
                }
            }
            snapshot.consolidatedCalibrations.forEach { (k, v) ->
                preservedCalibrations[k] = v
            }
            // Keep any conflicted embedded entries visible for verification without applying them
            latestProject.calibrations.values.forEach { v ->
                if (v.routeId in allowedRouteIds && v.id in snapshot.conflictingCalibrationIds) {
                    val key = KmzCalibrationEngine.recordStorageKey(v)
                    preservedCalibrations.putIfAbsent(key, v)
                }
            }
            snapshot.conflicts.flatMap { it.records }.forEach { entry ->
                if (entry.sourceRouteId in allowedRouteIds &&
                    preservedCalibrations.values.none { it.id == entry.calibrationId }
                ) {
                    val sourceRoute = loadedRoutes.firstOrNull { it.id == entry.sourceRouteId }
                    val embedded = sourceRoute?.embeddedCalibrations?.firstOrNull {
                        it.id == entry.calibrationId ||
                            (it.originalKmzMetres == entry.originalKmzMetres && it.manualReferenceMetres == entry.manualReferenceMetres)
                    }
                    if (embedded != null) {
                        val key = KmzCalibrationEngine.recordStorageKey(embedded)
                        preservedCalibrations.putIfAbsent(
                            key,
                            embedded.copy(projectId = latestProject.id, routeId = entry.sourceRouteId, routeFileName = entry.sourceFileName)
                        )
                    }
                }
            }

            val updatedProject = centralizedProjectRepository.updateProjectCalibration(
                projectId = projectId,
                snapshot = snapshot,
                mergedCalibrations = preservedCalibrations
            )

            if (activeManagedProject.value?.id == projectId && updatedProject != null) {
                val runtimeCalibrations = updatedProject.effectiveRuntimeCalibrations()
                _kmzCalibrationsMap.value = runtimeCalibrations
                preferencesManager.executeSafeEdit {
                    preferencesManager.saveAllKmzCalibrations(runtimeCalibrations)
                }
                val effRoute = activeRouteData.value?.let { r ->
                    updatedProject.selectedAlignmentId?.takeIf { it.isNotBlank() }?.let { r.copy(selectedAlignmentId = it) } ?: r
                }
                val seq = nextAlignmentMatchSequence()
                val refreshedMatch = computeAutoMatchForState(
                    loc = locationTracker.locationState.value,
                    route = effRoute,
                    calibrations = runtimeCalibrations
                )
                commitAutoMatchIfLatest(
                    sequence = seq,
                    result = refreshedMatch,
                    route = effRoute,
                    calibrations = runtimeCalibrations
                )
                CtecsNavigationTelemetryHub.updateTelemetry(matchResult = liveMatchResult.value)
            }
            snapshot
        }

    private fun captureLiveStateIntoActiveProject() {
        val current = activeManagedProject.value ?: return
        val liveDir = _smartDirectionPreferences.value
        val liveCam = cameraSettings.value
        val liveOverlay = overlayConfig.value
        val liveProfile = _projectProfile.value
        val updated = current.copy(
            selectedAlignmentId = selectedAlignmentId.value,
            calibrations = _kmzCalibrationsMap.value,
            gpsDirectionConfig = current.gpsDirectionConfig.copy(
                gpsAccuracyThresholdMeters = liveCam.gpsAccuracyThresholdMeters,
                routeMatchingRadiusMeters = liveCam.routeMatchingRadiusMeters,
                directionControlMode = liveDir.controlMode,
                manualSide = liveDir.normalizedManualSide ?: current.gpsDirectionConfig.manualSide,
                alignmentDirectionConvention = liveDir.alignmentConvention
            ),
            cameraConfig = current.cameraConfig.copy(
                showProjectInfo = liveOverlay.showProjectInfo,
                showChainage = liveOverlay.showChainage,
                showTimestampProjectId = liveOverlay.showTimestampProjectId,
                showTimestampWorkType = liveOverlay.showTimestampWorkType,
                showTimestampStretchName = liveOverlay.showTimestampStretchName,
                showTimestampNatureOfWork = liveOverlay.showTimestampNatureOfWork,
                defaultRoadSide = liveProfile.roadSide.label,
                defaultLane = liveProfile.lane,
                defaultWorkType = liveProfile.workType,
                defaultActivity = liveProfile.activity,
                defaultSubActivity = liveProfile.subActivity,
                customDescription = liveProfile.customDescription,
                separator = liveProfile.separator
            )
        )
        centralizedProjectRepository.updateProject(updated)
    }

    suspend fun initializeCentralizedProjects() {
        smartHighwayRepository.purgeLegacyAutoSeededProject()
        val existingRoutes = db.routeDao().getAllRoutes().first()
        val highwayProjects = db.highwayProjectDao().getAllProjects().first()
        val activeRouteId = activeRouteData.value?.id ?: existingRoutes.firstOrNull { it.isActive }?.id
        val active = centralizedProjectRepository.migrateLegacyIfNeeded(
            currentProfile = _projectProfile.value,
            definedProjects = definedProjects.value,
            highwayProjects = highwayProjects,
            existingRoutes = existingRoutes,
            activeRouteId = activeRouteId,
            existingCalibrations = _kmzCalibrationsMap.value,
            smartDirectionPrefs = _smartDirectionPreferences.value,
            cameraSettings = cameraSettings.value,
            overlayConfig = overlayConfig.value
        )
        if (active != null) {
            applyManagedProjectToRuntime(active)
        } else if (
            _projectProfile.value.highwayId == "NH-48 Delhi-Mumbai Expressway" ||
            _projectProfile.value.highwayId == "Default Highway Project"
        ) {
            val cleanProfile = _projectProfile.value.copy(
                projectId = "",
                highwayId = "",
                packageSection = "",
                startChainage = "",
                endChainage = "",
                workType = "",
                natureOfWork = "",
                laneConfiguration = ""
            )
            _projectProfile.value = cleanProfile
            preferencesManager.executeSafeEdit {
                preferencesManager.updateProjectProfile(cleanProfile)
                preferencesManager.updateDefinedProjects(emptyList())
            }
        }
    }

    private suspend fun applyManagedProjectToRuntime(project: com.example.model.ManagedProject) {
        // 1. Project profile & legacy definedProjects mirror
        val nextProfile = project.toProjectProfile()
        _projectProfile.value = nextProfile
        preferencesManager.executeSafeEdit {
            preferencesManager.updateProjectProfile(nextProfile)
            preferencesManager.updateDefinedProjects(
                centralizedProjectRepository.projects.value.map { it.toDefinedProject() }
            )
        }
        syncProjectToRepository(nextProfile)

        // 2. Project-isolated KMZ/KML alignment
        val primaryId = project.primaryRouteId
            ?: project.associatedRouteIds.firstOrNull()
        selectedAlignmentId.value = project.selectedAlignmentId
        preferencesManager.executeSafeEdit {
            preferencesManager.updateSelectedAlignmentId(project.selectedAlignmentId)
        }
        lastCalculatedMatchResult = null
        lastActiveCalibrationIdForHysteresis = null
        _manualSelectedCalibrationId.value = null
        _calibrationSelectionMode.value = com.example.model.CalibrationSelectionMode.AUTOMATIC
        _smartCalibrationNavSummary.value = com.example.model.SmartCalibrationNavSummary()
        KmzCalibrationEngine.clearAnchorCache()
        progressionTracker.resetChainageFilter()
        ChainageMatcher.resetJumpValidationState()

        if (!primaryId.isNullOrBlank()) {
            routeRepository.setActiveRoute(primaryId)
        } else {
            routeRepository.clearActiveRoute()
        }

        // 3. Project-isolated manual KMZ calibrations (zero cross-project bleed & zero conflicting application!)
        val runtimeCals = project.effectiveRuntimeCalibrations()
        _kmzCalibrationsMap.value = runtimeCals
        preferencesManager.executeSafeEdit {
            preferencesManager.saveAllKmzCalibrations(runtimeCals)
        }
        syncKmzCalibrationDerivedState(
            route = activeRouteData.value,
            calibrations = runtimeCals,
            match = _autoMatchStateFlow.value
        )
        // Rebuild consolidated project calibration if missing or out-of-sync with attached file list
        val existingSnap = project.projectCalibration
        if (project.associatedRouteIds.isNotEmpty() &&
            (existingSnap == null || existingSnap.fileCount != project.associatedRouteIds.distinct().size)
        ) {
            recalibrateProjectAsync(project.id)
        }

        // 4. Project-specific GPS & Direction configuration
        val gpsCfg = project.gpsDirectionConfig
        val nextDirPrefs = _smartDirectionPreferences.value.copy(
            controlMode = gpsCfg.directionControlMode,
            manualOverrideSide = gpsCfg.manualSide,
            alignmentConvention = gpsCfg.alignmentDirectionConvention
        )
        _smartDirectionPreferences.value = nextDirPrefs
        val nextOverlayConfig = _overlayConfig.value.copy(
            showProjectInfo = project.cameraConfig.showProjectInfo,
            showChainage = project.cameraConfig.showChainage,
            showTimestampProjectId = project.cameraConfig.showTimestampProjectId,
            showTimestampWorkType = project.cameraConfig.showTimestampWorkType,
            showTimestampStretchName = project.cameraConfig.showTimestampStretchName,
            showTimestampNatureOfWork = project.cameraConfig.showTimestampNatureOfWork
        )
        _overlayConfig.value = nextOverlayConfig
        preferencesManager.executeSafeEdit {
            preferencesManager.updateSmartDirectionPreferences(nextDirPrefs)
            preferencesManager.updateCameraSettings(
                cameraSettings.value.copy(
                    gpsAccuracyThresholdMeters = gpsCfg.gpsAccuracyThresholdMeters,
                    routeMatchingRadiusMeters = gpsCfg.routeMatchingRadiusMeters
                )
            )
            preferencesManager.updateOverlayConfig(nextOverlayConfig)
        }

        // 4b. Sync project-specific MoRTH specification profile to Weather & Quality Inspection engines
        val syncedContractSpec = project.morthSpecProfile.toContractSpecificationConfig(
            projectName = project.name,
            base = weatherIntelligenceSettings.value.contractSpec
        )
        preferencesManager.executeSafeEdit {
            preferencesManager.updateWeatherIntelligenceSettings(
                weatherIntelligenceSettings.value.copy(contractSpec = syncedContractSpec)
            )
        }
        com.example.ui.tools.MorthIrcStandardsRepository.syncFromProjectProfile(project.morthSpecProfile)

        // 5. Recompute live chainage match against the newly active project's alignment & calibrations
        val activeRoute = activeRouteData.value?.let { r ->
            project.selectedAlignmentId?.takeIf { it.isNotBlank() }?.let { r.copy(selectedAlignmentId = it) } ?: r
        }
        val seq = nextAlignmentMatchSequence()
        val refreshedMatch = computeAutoMatchForState(
            loc = locationTracker.locationState.value,
            route = activeRoute,
            calibrations = runtimeCals
        )
        commitAutoMatchIfLatest(
            sequence = seq,
            result = refreshedMatch,
            route = activeRoute,
            calibrations = runtimeCals
        )
        CtecsNavigationTelemetryHub.updateTelemetry(matchResult = liveMatchResult.value)
    }

    /**
     * Authoritative Active Project identifier for associating photos, videos, surveys,
     * DPRs, site activities, and QC records under the currently selected Active Project.
     */
    fun activeProjectKey(): String {
        val active = activeManagedProject.value
        return active?.projectCode?.takeIf { it.isNotBlank() }
            ?: active?.id?.takeIf { it.isNotBlank() }
            ?: _projectProfile.value.projectId.takeIf { it.isNotBlank() }
            ?: _projectProfile.value.highwayId.takeIf { it.isNotBlank() }
            ?: ""
    }

    data class CreateProjectFormDraft(
        val projectId: String = "",
        val projectName: String = "",
        val stretchName: String = "",
        val workType: String = "",
        val natureOfWork: String = "",
        val laneConfig: String = "",
        val startChainage: String = "",
        val endChainage: String = "",
        val stagedRoutes: List<RouteData> = emptyList(),
        val stagedUrls: List<String> = emptyList(),
        val primaryRouteId: String? = null,
        val generatedSurveyRouteIds: Set<String> = emptySet(),
        val activateImmediately: Boolean = true,
        val isReopenRequested: Boolean = false
    )

    private val _createProjectDraft = MutableStateFlow<CreateProjectFormDraft?>(null)
    val createProjectDraft: StateFlow<CreateProjectFormDraft?> = _createProjectDraft.asStateFlow()

    private val _newProjectSurveyDraft = MutableStateFlow<CreateProjectFormDraft?>(null)
    val newProjectSurveyDraft: StateFlow<CreateProjectFormDraft?> = _newProjectSurveyDraft.asStateFlow()

    private var newProjectSurveyReturnTab: AppTab? = null

    fun saveCreateProjectDraft(draft: CreateProjectFormDraft) {
        _createProjectDraft.value = draft
    }

    fun consumeCreateProjectReopenRequest() {
        val current = _createProjectDraft.value ?: return
        if (current.isReopenRequested) {
            _createProjectDraft.value = current.copy(isReopenRequested = false)
        }
    }

    fun clearCreateProjectDraft() {
        _createProjectDraft.value = null
        _newProjectSurveyDraft.value = null
        newProjectSurveyReturnTab = null
    }

    fun launchSurveyForNewProject(draft: CreateProjectFormDraft) {
        val saved = draft.copy(isReopenRequested = true)
        _createProjectDraft.value = saved
        _newProjectSurveyDraft.value = saved
        newProjectSurveyReturnTab = _currentTab.value.takeIf { it == AppTab.PROJECTS || it == AppTab.ROUTES } ?: AppTab.PROJECTS
        setTab(AppTab.SURVEY)
    }

    fun cancelNewProjectSurvey() {
        val returnTab = newProjectSurveyReturnTab ?: AppTab.PROJECTS
        _newProjectSurveyDraft.value = null
        newProjectSurveyReturnTab = null
        _createProjectDraft.value = _createProjectDraft.value?.copy(isReopenRequested = true)
        setTab(returnTab)
    }

    fun completeNewProjectSurveyAndAttachKmz(
        session: com.example.survey.model.SurveySession,
        onComplete: (Result<RouteData>) -> Unit = {}
    ) {
        viewModelScope.launch {
            _isImportingRoute.value = true
            _routeImportError.value = null
            _routeImportStatus.value = "Generating KMZ from recorded survey..."
            try {
                val points = surveyManager.repository.getPointsSync(session.id)
                if (points.size < 2) {
                    val err = IllegalStateException("Record at least 2 GPS points before saving a survey KMZ.")
                    _routeImportError.value = err.message
                    showToast(err.message ?: "Insufficient GPS points", ToastType.WARNING)
                    onComplete(Result.failure(err))
                    return@launch
                }
                val markers = surveyManager.repository.getMarkersSync(session.id)
                val overrideMaster = if (surveyManager.activeSession.value?.id == session.id ||
                    surveyManager.mergedMasterCentreline.value.size >= 2
                ) {
                    surveyManager.mergedMasterCentreline.value.takeIf { it.size >= 2 }
                } else null

                val kmzFile = com.example.survey.export.KmzSurveyExporter.exportKmzFile(
                    context = getApplication(),
                    session = session,
                    points = points,
                    markers = markers,
                    calibrations = emptyList(), // Survey Mode strictly applies ZERO calibration
                    overrideMasterCentreline = overrideMaster
                )

                val importResult = routeRepository.importRouteFromUri(
                    uri = Uri.fromFile(kmzFile),
                    displayName = kmzFile.name,
                    activateImmediately = false, // Never switch or activate a separate project
                    forceNewId = true
                )
                if (importResult.isSuccess) {
                    val generatedRoute = importResult.getOrThrow()
                    val baseDraft = _createProjectDraft.value ?: _newProjectSurveyDraft.value ?: CreateProjectFormDraft()
                    val updatedRoutes = baseDraft.stagedRoutes.filterNot { it.id == generatedRoute.id } + generatedRoute
                    val updatedPrimary = baseDraft.primaryRouteId ?: generatedRoute.id
                    _createProjectDraft.value = baseDraft.copy(
                        stagedRoutes = updatedRoutes,
                        primaryRouteId = updatedPrimary,
                        generatedSurveyRouteIds = baseDraft.generatedSurveyRouteIds + generatedRoute.id,
                        isReopenRequested = true
                    )
                    _routeImportStatus.value = "Survey KMZ attached: ${generatedRoute.fileName}"
                    showToast("Survey KMZ attached: ${generatedRoute.fileName}", ToastType.SUCCESS)
                    val returnTab = newProjectSurveyReturnTab ?: AppTab.PROJECTS
                    _newProjectSurveyDraft.value = null
                    newProjectSurveyReturnTab = null
                    setTab(returnTab)
                } else {
                    val msg = importResult.exceptionOrNull()?.message ?: "Failed to attach generated KMZ"
                    _routeImportError.value = msg
                    showToast(msg, ToastType.ERROR)
                }
                onComplete(importResult)
            } catch (e: Exception) {
                val msg = e.message ?: "Failed to generate survey KMZ"
                _routeImportError.value = msg
                showToast(msg, ToastType.ERROR)
                onComplete(Result.failure(e))
            } finally {
                _isImportingRoute.value = false
            }
        }
    }

    fun isProjectIdAvailable(candidateId: String, excludeInternalId: String? = null): Boolean =
        centralizedProjectRepository.isProjectIdUnique(candidateId, excludeInternalId)

    fun stageAlignmentFromUri(
        uri: Uri,
        displayName: String,
        onComplete: (Result<RouteData>) -> Unit
    ) {
        if (_isImportingRoute.value) {
            showToast("Import already in progress...", ToastType.INFO)
            return
        }
        activeRouteImportCancelled.set(false)
        activeRouteImportJob = viewModelScope.launch {
            _isImportingRoute.value = true
            _routeImportError.value = null
            _routeImportStatus.value = "Validating & parsing $displayName..."
            _routeImportProgress.value = RouteImportProgress(displayName, "Reading file...", 5)
            try {
                val result = routeRepository.importRouteFromUri(
                    uri = uri,
                    displayName = displayName,
                    activateImmediately = false,
                    forceNewId = true,
                    onProgress = { stage, pct ->
                        if (!activeRouteImportCancelled.get()) {
                            _routeImportProgress.value = RouteImportProgress(displayName, stage, pct)
                            _routeImportStatus.value = stage
                        }
                    },
                    isCancelled = { activeRouteImportCancelled.get() }
                )
                if (result.isSuccess) {
                    val data = result.getOrThrow()
                    _routeImportStatus.value = "Validated '${data.fileName}' (${data.markers.size} markers)"
                } else {
                    handleRouteImportFailure(result.exceptionOrNull(), "Validation failed")
                }
                onComplete(result)
            } catch (ce: kotlinx.coroutines.CancellationException) {
                handleRouteImportFailure(ce, "Import cancelled")
                onComplete(Result.failure(ce))
            } finally {
                _routeImportProgress.value = null
                _isImportingRoute.value = false
                activeRouteImportJob = null
            }
        }
    }

    fun stageAlignmentFromUrl(
        rawUrl: String,
        onComplete: (Result<RouteData>) -> Unit
    ) {
        val trimmedUrl = rawUrl.trim()
        if (trimmedUrl.isEmpty()) {
            onComplete(Result.failure(IllegalArgumentException("Please enter a valid KMZ/KML URL.")))
            return
        }
        viewModelScope.launch {
            _isImportingRoute.value = true
            _routeImportError.value = null
            _routeImportStatus.value = "Downloading & validating KMZ/KML URL..."
            try {
                val result = routeRepository.importRouteFromUrl(
                    rawUrl = trimmedUrl,
                    activateImmediately = false,
                    forceNewId = true
                )
                if (result.isSuccess) {
                    val data = result.getOrThrow()
                    _routeImportStatus.value = "Validated '${data.name}' (${data.markers.size} markers)"
                } else {
                    _routeImportStatus.value = null
                    _routeImportError.value = result.exceptionOrNull()?.message ?: "URL import failed"
                }
                onComplete(result)
            } finally {
                _isImportingRoute.value = false
            }
        }
    }

    fun deleteStagedAlignment(routeId: String) {
        viewModelScope.launch {
            routeRepository.deleteRoute(routeId)
        }
    }

    fun loadAlignmentPreview(routeId: String, onLoaded: (RouteData?) -> Unit) {
        viewModelScope.launch {
            val preview = routeRepository.loadRouteDataPreview(routeId)
            onLoaded(preview)
        }
    }

    suspend fun activateManagedProjectSync(
        projectId: String,
        fromAutoSwitch: Boolean = false
    ): com.example.model.ManagedProject? {
        // SURVEY MODE LOCK: Block any automatic or manual switch to a different project while survey is locked
        val lockedSurvey = surveyManager.activeSession.value
        if (surveyManager.isSurveyProjectLocked() && lockedSurvey?.lockedProjectId != projectId) {
            return null
        }
        if (activeManagedProject.value?.id != projectId) {
            captureLiveStateIntoActiveProject()
        }
        val activated = centralizedProjectRepository.activateProject(projectId) ?: return null
        if (!fromAutoSwitch) {
            autoProjectDetector.onManualProjectSelected(
                projectId = projectId,
                currentPoint = locationTracker.locationState.value.point
            )
            val label = activated.projectCode.ifBlank { activated.name }.uppercase(java.util.Locale.ROOT)
            _autoProjectStatus.value = _autoProjectStatus.value.copy(
                status = com.example.model.AutoProjectMatchStatus.MANUAL_OVERRIDE,
                activeProjectId = activated.id,
                activeProjectName = activated.name,
                compactStatusText = "$label · ACTIVE"
            )
        }
        applyManagedProjectToRuntime(activated)
        return activated
    }

    fun activateManagedProject(projectId: String) {
        if (surveyManager.isSurveyProjectLocked() && surveyManager.activeSession.value?.lockedProjectId != projectId) {
            showToast("Stop & Save Survey before switching projects", ToastType.WARNING)
            return
        }
        viewModelScope.launch {
            val activated = activateManagedProjectSync(projectId, fromAutoSwitch = false)
            if (activated != null) {
                showToast("Active project: ${activated.name}", ToastType.SUCCESS)
                _uiMessages.emit(UiMessage.Success("Activated project '${activated.name}'"))
                com.example.voice.CtecsVoiceManager.speak(
                    context = getApplication(),
                    text = com.example.model.VoiceAnnouncementFormatter.formatProjectEvent(activated.name),
                    priority = com.example.model.VoicePriority.INFO,
                    sourceModule = "project",
                    dedupKey = "project_switch_${activated.id}",
                    replaceCategoryKey = "project_status"
                )
            }
        }
    }

    suspend fun createManagedProjectSync(
        project: com.example.model.ManagedProject,
        activateImmediately: Boolean = false
    ): com.example.model.ManagedProject {
        if (activateImmediately) {
            captureLiveStateIntoActiveProject()
        }
        val created = centralizedProjectRepository.createProject(project, activateImmediately = activateImmediately)
        if (created.isActive) {
            applyManagedProjectToRuntime(created)
        } else {
            preferencesManager.executeSafeEdit {
                preferencesManager.updateDefinedProjects(
                    centralizedProjectRepository.projects.value.map { it.toDefinedProject() }
                )
            }
        }
        return created
    }

    fun createManagedProject(
        project: com.example.model.ManagedProject,
        activateImmediately: Boolean = false,
        onCreated: ((com.example.model.ManagedProject) -> Unit)? = null
    ) {
        viewModelScope.launch {
            val created = createManagedProjectSync(project, activateImmediately)
            showToast("Created project '${created.name}'", ToastType.SUCCESS)
            onCreated?.invoke(created)
        }
    }

    suspend fun updateManagedProjectSync(updated: com.example.model.ManagedProject): com.example.model.ManagedProject {
        val saved = centralizedProjectRepository.updateProject(updated)
        if (saved.isActive) {
            applyManagedProjectToRuntime(saved)
        } else {
            preferencesManager.executeSafeEdit {
                preferencesManager.updateDefinedProjects(
                    centralizedProjectRepository.projects.value.map { it.toDefinedProject() }
                )
            }
        }
        return saved
    }

    fun updateManagedProject(updated: com.example.model.ManagedProject, silent: Boolean = false) {
        viewModelScope.launch {
            val saved = updateManagedProjectSync(updated)
            if (!silent) {
                showToast("Saved '${saved.name}'", ToastType.SETTINGS_SAVED)
            }
        }
    }

    /**
     * Updates the project-specific MoRTH/IRC/IS compliance profile and syncs Weather & QC tools.
     */
    fun updateProjectMorthSpecProfile(
        projectId: String,
        profile: com.example.morth.ProjectMorthSpecProfile
    ) {
        viewModelScope.launch {
            val existing = centralizedProjectRepository.getProjectById(projectId) ?: return@launch
            val saved = updateManagedProjectSync(
                existing.copy(
                    morthSpecProfile = profile
                )
            )
            showToast(
                "Saved MoRTH specs (${saved.morthSpecProfile.selectedRevision.shortLabel}) for '${saved.name}'",
                ToastType.SETTINGS_SAVED
            )
        }
    }

    /**
     * Explicitly records authorised confirmation to adopt MoRTH Sixth Revision (Oct 2026)
     * per Circular No. 407.29 dated 29 October 2026 (NH effective 1 January 2027).
     * Never triggered silently.
     */
    fun confirmProjectSixthRevisionAdoption(
        projectId: String,
        verifiedBy: String = "Authorised Engineer"
    ) {
        val existing = centralizedProjectRepository.getProjectById(projectId) ?: return
        val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            .format(java.util.Date())
        val updatedProfile = existing.morthSpecProfile.copy(
            selectedRevision = com.example.model.MoRTHRevision.SIXTH_REVISION_2026,
            sixthRevisionConfirmedByAuthority = true,
            contractSpecification = "MoRTH Specifications for Road and Bridge Works (6th Revision, Oct 2026)",
            lastVerifiedDate = existing.morthSpecProfile.lastVerifiedDate.ifBlank { today },
            verifiedByAuthority = existing.morthSpecProfile.verifiedByAuthority.ifBlank { verifiedBy }
        )
        updateProjectMorthSpecProfile(projectId, updatedProfile)
    }

    /**
     * Unified auto-save & runtime sync for Project Quick Settings & Camera Configuration.
     * Preserves all non-camera project records, alignments, calibrations, and EXIF metadata,
     * and synchronizes changes immediately with Camera preview, Photo/Video timestamp overlay,
     * and ProjectProfile without disturbing active GPS/route matching.
     */
    suspend fun updateProjectQuickSettingsSync(
        updated: com.example.model.ManagedProject,
        roadSideExplicitlyChanged: Boolean = false
    ): com.example.model.ManagedProject {
        val existing = centralizedProjectRepository.getProjectById(updated.id)
        val candidateCode = updated.projectCode.trim()
        val safeProjectCode = when {
            candidateCode.isEmpty() -> existing?.projectCode?.ifBlank { updated.id } ?: updated.id
            !isProjectIdAvailable(candidateCode, excludeInternalId = updated.id) ->
                existing?.projectCode?.ifBlank { updated.id } ?: updated.id
            else -> candidateCode
        }
        val cleanWorkType = updated.workType.trim()
        val syncedCamCfg = updated.cameraConfig.copy(
            defaultWorkType = if (cleanWorkType.isNotEmpty()) {
                com.example.model.ManagedProject.shortWorkTypeTag(cleanWorkType)
            } else {
                ""
            },
            defaultLane = updated.cameraConfig.defaultLane.trim(),
            defaultActivity = updated.cameraConfig.defaultActivity.trim(),
            defaultSubActivity = updated.cameraConfig.defaultSubActivity.trim(),
            customDescription = updated.cameraConfig.customDescription.trim(),
            separator = updated.cameraConfig.separator.ifBlank { "||" }
        )
        val syncedGpsCfg = if (roadSideExplicitlyChanged) {
            updated.gpsDirectionConfig.copy(
                directionControlMode = com.example.model.DirectionControlMode.MANUAL_OVERRIDE,
                manualSide = syncedCamCfg.defaultRoadSide
            )
        } else {
            updated.gpsDirectionConfig
        }
        val normalized = updated.copy(
            projectCode = safeProjectCode,
            location = updated.location.trim(),
            workType = cleanWorkType,
            natureOfWork = updated.natureOfWork.trim(),
            cameraConfig = syncedCamCfg,
            gpsDirectionConfig = syncedGpsCfg
        )
        val saved = centralizedProjectRepository.updateProject(normalized)

        if (saved.isActive) {
            val nextProfile = saved.toProjectProfile()
            _projectProfile.value = nextProfile
            val nextOverlay = _overlayConfig.value.copy(
                showProjectInfo = saved.cameraConfig.showProjectInfo,
                showChainage = saved.cameraConfig.showChainage,
                showTimestampProjectId = saved.cameraConfig.showTimestampProjectId,
                showTimestampWorkType = saved.cameraConfig.showTimestampWorkType,
                showTimestampStretchName = saved.cameraConfig.showTimestampStretchName,
                showTimestampNatureOfWork = saved.cameraConfig.showTimestampNatureOfWork
            )
            _overlayConfig.value = nextOverlay
            if (roadSideExplicitlyChanged) {
                updateSide(RoadSide.fromString(saved.cameraConfig.defaultRoadSide))
            }
            preferencesManager.executeSafeEdit {
                preferencesManager.updateProjectProfile(nextProfile)
                preferencesManager.updateOverlayConfig(nextOverlay)
                preferencesManager.updateDefinedProjects(
                    centralizedProjectRepository.projects.value.map { it.toDefinedProject() }
                )
            }
            syncProjectToRepository(nextProfile)
        } else {
            preferencesManager.executeSafeEdit {
                preferencesManager.updateDefinedProjects(
                    centralizedProjectRepository.projects.value.map { it.toDefinedProject() }
                )
            }
        }
        return saved
    }

    fun updateProjectQuickSettings(
        updated: com.example.model.ManagedProject,
        roadSideExplicitlyChanged: Boolean = false,
        silent: Boolean = true,
        toastMessage: String? = null
    ) {
        viewModelScope.launch {
            val saved = updateProjectQuickSettingsSync(updated, roadSideExplicitlyChanged)
            if (!silent) {
                showToast(toastMessage ?: "Saved '${saved.name}'", ToastType.SETTINGS_SAVED)
            }
        }
    }

    /**
     * Auto-saves Camera Timestamp Metadata visibility (Project ID, Work Type, Stretch Name, Nature of Work)
     * strictly for the currently Active Project ID and updates live Camera/Photo/Video overlay config immediately.
     */
    suspend fun updateActiveProjectTimestampMetadataVisibilitySync(
        showProjectId: Boolean? = null,
        showWorkType: Boolean? = null,
        showStretchName: Boolean? = null,
        showNatureOfWork: Boolean? = null
    ): com.example.model.ManagedProject? {
        val current = activeManagedProject.value ?: return null
        val nextCameraCfg = current.cameraConfig.copy(
            showProjectInfo = true,
            showTimestampProjectId = showProjectId ?: current.cameraConfig.showTimestampProjectId,
            showTimestampWorkType = showWorkType ?: current.cameraConfig.showTimestampWorkType,
            showTimestampStretchName = showStretchName ?: current.cameraConfig.showTimestampStretchName,
            showTimestampNatureOfWork = showNatureOfWork ?: current.cameraConfig.showTimestampNatureOfWork
        )
        val saved = centralizedProjectRepository.updateProject(current.copy(cameraConfig = nextCameraCfg))
        val nextOverlay = _overlayConfig.value.copy(
            showProjectInfo = true,
            showTimestampProjectId = saved.cameraConfig.showTimestampProjectId,
            showTimestampWorkType = saved.cameraConfig.showTimestampWorkType,
            showTimestampStretchName = saved.cameraConfig.showTimestampStretchName,
            showTimestampNatureOfWork = saved.cameraConfig.showTimestampNatureOfWork
        )
        _overlayConfig.value = nextOverlay
        preferencesManager.executeSafeEdit {
            preferencesManager.editOverlayConfig { cfg ->
                cfg.copy(
                    showProjectInfo = true,
                    showTimestampProjectId = saved.cameraConfig.showTimestampProjectId,
                    showTimestampWorkType = saved.cameraConfig.showTimestampWorkType,
                    showTimestampStretchName = saved.cameraConfig.showTimestampStretchName,
                    showTimestampNatureOfWork = saved.cameraConfig.showTimestampNatureOfWork
                )
            }
        }
        return saved
    }

    fun updateActiveProjectTimestampMetadataVisibility(
        showProjectId: Boolean? = null,
        showWorkType: Boolean? = null,
        showStretchName: Boolean? = null,
        showNatureOfWork: Boolean? = null
    ) {
        viewModelScope.launch {
            updateActiveProjectTimestampMetadataVisibilitySync(
                showProjectId = showProjectId,
                showWorkType = showWorkType,
                showStretchName = showStretchName,
                showNatureOfWork = showNatureOfWork
            )
        }
    }

    fun archiveManagedProject(projectId: String, archived: Boolean) {
        viewModelScope.launch {
            val wasActive = activeManagedProject.value?.id == projectId
            if (wasActive && archived) {
                captureLiveStateIntoActiveProject()
            }
            val updated = centralizedProjectRepository.setArchived(projectId, archived)
            if (wasActive && archived) {
                centralizedProjectRepository.activeProject.value?.let { nextActive ->
                    applyManagedProjectToRuntime(nextActive)
                }
            }
            if (updated != null) {
                showToast(
                    if (archived) "Archived '${updated.name}'" else "Restored '${updated.name}'",
                    ToastType.INFO
                )
            }
        }
    }

    suspend fun deleteManagedProjectSync(projectId: String): Boolean {
        val target = centralizedProjectRepository.getProjectById(projectId) ?: return false
        val wasActive = target.isActive
        val deleted = centralizedProjectRepository.deleteProject(projectId)
        if (!deleted) return false

        // Clean up orphaned KMZ routes exclusively owned by the deleted project
        val remainingProjects = centralizedProjectRepository.projects.value
        val stillReferencedRouteIds = remainingProjects.flatMap { it.associatedRouteIds }.toSet()
        target.associatedRouteIds.forEach { rid ->
            if (rid !in stillReferencedRouteIds) {
                routeRepository.deleteRoute(rid)
                offlineMapSyncManager.deleteProjectOfflineData(getApplication(), rid)
            }
        }

        if (_selectedProjectDashboardId.value == projectId) {
            closeProjectDashboard()
        }

        smartHighwayRepository.deleteProjectById(target.id)
        if (target.name.isNotBlank()) {
            smartHighwayRepository.deleteProjectById(target.name)
        }

        if (wasActive) {
            val nextActive = centralizedProjectRepository.activeProject.value
            if (nextActive != null) {
                applyManagedProjectToRuntime(nextActive)
            } else {
                val clearedProfile = _projectProfile.value.copy(
                    projectId = "",
                    highwayId = "",
                    packageSection = "",
                    startChainage = "",
                    endChainage = "",
                    workType = "",
                    natureOfWork = "",
                    laneConfiguration = ""
                )
                _projectProfile.value = clearedProfile
                lastCalculatedMatchResult = null
                progressionTracker.resetChainageFilter()
                ChainageMatcher.resetJumpValidationState()
                routeRepository.clearActiveRoute()
                _kmzCalibrationsMap.value = emptyMap()
                preferencesManager.executeSafeEdit {
                    preferencesManager.updateProjectProfile(clearedProfile)
                    preferencesManager.saveAllKmzCalibrations(emptyMap())
                }
                val seq = nextAlignmentMatchSequence()
                val clearedMatch = computeAutoMatchForState(
                    loc = locationTracker.locationState.value,
                    route = null,
                    calibrations = emptyMap()
                )
                commitAutoMatchIfLatest(
                    sequence = seq,
                    result = clearedMatch,
                    route = null,
                    calibrations = emptyMap()
                )
            }
        }
        preferencesManager.executeSafeEdit {
            preferencesManager.updateDefinedProjects(remainingProjects.map { it.toDefinedProject() })
        }
        return true
    }

    fun deleteManagedProject(projectId: String) {
        viewModelScope.launch {
            val name = centralizedProjectRepository.getProjectById(projectId)?.name ?: "Project"
            if (deleteManagedProjectSync(projectId)) {
                showToast("Deleted '$name'", ToastType.INFO)
            }
        }
    }

    fun importAlignmentForProject(
        projectId: String,
        uri: Uri,
        displayName: String,
        onComplete: ((Result<RouteData>) -> Unit)? = null
    ) {
        if (_isImportingRoute.value) {
            showToast("Import already in progress...", ToastType.INFO)
            return
        }
        activeRouteImportCancelled.set(false)
        activeRouteImportJob = viewModelScope.launch {
            _isImportingRoute.value = true
            _routeImportError.value = null
            _routeImportStatus.value = "Importing & parsing $displayName..."
            _routeImportProgress.value = RouteImportProgress(displayName, "Reading file...", 5)
            try {
                val isTargetActive = activeManagedProject.value?.id == projectId
                val result = routeRepository.importRouteFromUri(
                    uri = uri,
                    displayName = displayName,
                    activateImmediately = isTargetActive,
                    forceNewId = true,
                    onProgress = { stage, pct ->
                        if (!activeRouteImportCancelled.get()) {
                            _routeImportProgress.value = RouteImportProgress(displayName, stage, pct)
                            _routeImportStatus.value = stage
                        }
                    },
                    isCancelled = { activeRouteImportCancelled.get() }
                )
                if (result.isSuccess) {
                    val data = result.getOrThrow()
                    centralizedProjectRepository.attachRouteToProject(
                        projectId = projectId,
                        routeId = data.id,
                        setAsPrimary = true
                    )
                    recalibrateProjectAsync(projectId)
                    if (isTargetActive) {
                        selectedAlignmentId.value = null
                        preferencesManager.updateSelectedAlignmentId(null)
                        lastCalculatedMatchResult = null
                        progressionTracker.resetChainageFilter()
                    }
                    val msg = "Imported '${data.fileName}' (${data.markers.size} markers)"
                    _routeImportStatus.value = msg
                    showToast(msg, ToastType.SUCCESS)
                } else {
                    handleRouteImportFailure(result.exceptionOrNull(), "Import failed")
                }
                onComplete?.invoke(result)
            } catch (ce: kotlinx.coroutines.CancellationException) {
                handleRouteImportFailure(ce, "Import cancelled")
                onComplete?.invoke(Result.failure(ce))
            } finally {
                _routeImportProgress.value = null
                _isImportingRoute.value = false
                activeRouteImportJob = null
            }
        }
    }

    // -------------------------------------------------------------------------
    // System-Wide External KMZ/KML File Detection & Import Integration
    // -------------------------------------------------------------------------
    private val _externalImportState = MutableStateFlow<com.example.parser.ExternalImportUiState?>(null)
    val externalImportState: StateFlow<com.example.parser.ExternalImportUiState?> =
        _externalImportState.asStateFlow()

    fun onExternalKmzUrisReceived(uris: List<Uri>, intentMimeType: String? = null) {
        if (uris.isEmpty()) return
        if (_externalImportState.value?.step == com.example.parser.ExternalImportStep.IMPORTING) {
            showToast("Import already in progress", ToastType.INFO)
            return
        }
        viewModelScope.launch {
            val previousFiles = _externalImportState.value?.files.orEmpty()
            val staged = withContext(Dispatchers.IO) {
                if (previousFiles.isNotEmpty()) {
                    com.example.parser.ExternalKmzKmlImportHandler.cleanupStagedFiles(previousFiles)
                }
                com.example.parser.ExternalKmzKmlImportHandler.stageAndValidateUris(
                    context = getApplication(),
                    uris = uris,
                    intentMimeType = intentMimeType
                )
            }
            if (staged.isEmpty()) return@launch
            val suggested = com.example.parser.ExternalKmzKmlImportHandler.suggestProjectName(staged)
            _externalImportState.value = com.example.parser.ExternalImportUiState(
                files = staged,
                step = com.example.parser.ExternalImportStep.CHOICE,
                suggestedProjectName = suggested
            )
        }
    }

    fun openExternalImportCreateProject() {
        val current = _externalImportState.value ?: return
        if (current.importableFiles.isEmpty()) return
        _externalImportState.value = current.copy(
            step = com.example.parser.ExternalImportStep.CREATE_PROJECT,
            errorMessage = null
        )
    }

    fun openExternalImportSelectProject() {
        val current = _externalImportState.value ?: return
        if (current.importableFiles.isEmpty()) return
        _externalImportState.value = current.copy(
            step = com.example.parser.ExternalImportStep.SELECT_PROJECT,
            errorMessage = null
        )
    }

    fun backToExternalImportChoice() {
        val current = _externalImportState.value ?: return
        if (current.step == com.example.parser.ExternalImportStep.IMPORTING) return
        _externalImportState.value = current.copy(
            step = com.example.parser.ExternalImportStep.CHOICE,
            errorMessage = null
        )
    }

    fun dismissExternalImport() {
        val current = _externalImportState.value ?: return
        if (current.step == com.example.parser.ExternalImportStep.IMPORTING) return
        _externalImportState.value = null
        viewModelScope.launch(Dispatchers.IO) {
            com.example.parser.ExternalKmzKmlImportHandler.cleanupStagedFiles(current.files)
        }
    }

    fun importExternalFilesIntoNewProject(rawProjectName: String) {
        val current = _externalImportState.value ?: return
        if (current.step == com.example.parser.ExternalImportStep.IMPORTING) return
        val projectName = rawProjectName.trim()
        if (projectName.isEmpty()) {
            _externalImportState.value = current.copy(errorMessage = "Enter a project name")
            return
        }
        val importable = current.importableFiles
        if (importable.isEmpty()) {
            _externalImportState.value = current.copy(errorMessage = "No valid KMZ/KML files")
            return
        }

        viewModelScope.launch {
            _externalImportState.value = current.copy(
                step = com.example.parser.ExternalImportStep.IMPORTING,
                errorMessage = null,
                currentFileIndex = 0,
                totalToImport = importable.size,
                progressText = "Creating '$projectName'..."
            )

            var createdProject: com.example.model.ManagedProject? = null
            var importedCount = 0
            var failedCount = 0
            var firstError: String? = null

            try {
                createdProject = createManagedProjectSync(
                    project = com.example.model.ManagedProject(name = projectName),
                    activateImmediately = true
                )
                val targetProjectId = createdProject.id

                importable.forEachIndexed { index, item ->
                    val stagedFile = item.stagedFile ?: return@forEachIndexed
                    _externalImportState.value = _externalImportState.value?.copy(
                        currentFileIndex = index + 1,
                        progressText = "${index + 1}/${importable.size}: ${item.displayName}"
                    )
                    val isPrimary = index == 0
                    val result = routeRepository.importRouteFromUri(
                        uri = Uri.fromFile(stagedFile),
                        displayName = item.displayName,
                        activateImmediately = isPrimary,
                        forceNewId = true
                    )
                    if (result.isSuccess) {
                        val route = result.getOrThrow()
                        centralizedProjectRepository.attachRouteToProject(
                            projectId = targetProjectId,
                            routeId = route.id,
                            setAsPrimary = isPrimary
                        )
                        importedCount++
                    } else {
                        failedCount++
                        if (firstError == null) {
                            firstError = result.exceptionOrNull()?.message
                        }
                    }
                }

                if (importedCount > 0) {
                    recalibrateProjectAsync(targetProjectId)
                    openProjectManagement(
                        projectId = targetProjectId,
                        section = com.example.model.ProjectDashboardSection.KMZ_KML_MANAGEMENT
                    )
                }

                val skippedBatch = current.files.count {
                    it.status == com.example.parser.ExternalImportFileStatus.DUPLICATE_IN_BATCH
                }
                val message = when {
                    importedCount > 0 && failedCount == 0 && skippedBatch == 0 ->
                        if (importedCount == 1) "Import completed" else "Imported $importedCount files"
                    importedCount > 0 ->
                        "Imported $importedCount" +
                            (if (skippedBatch > 0) ", $skippedBatch duplicate" else "") +
                            (if (failedCount > 0) ", $failedCount failed" else "")
                    else -> firstError ?: "Invalid KMZ/KML"
                }
                showToast(
                    message,
                    if (importedCount > 0) ToastType.SUCCESS else ToastType.ERROR
                )
            } finally {
                val filesToClean = current.files
                _externalImportState.value = null
                withContext(Dispatchers.IO) {
                    com.example.parser.ExternalKmzKmlImportHandler.cleanupStagedFiles(filesToClean)
                }
            }
        }
    }

    fun importExternalFilesIntoExistingProject(projectId: String) {
        val current = _externalImportState.value ?: return
        if (current.step == com.example.parser.ExternalImportStep.IMPORTING) return
        val targetProject = centralizedProjectRepository.getProjectById(projectId) ?: run {
            _externalImportState.value = current.copy(errorMessage = "Project not found")
            return
        }
        val importable = current.importableFiles
        if (importable.isEmpty()) {
            _externalImportState.value = current.copy(errorMessage = "No valid KMZ/KML files")
            return
        }

        viewModelScope.launch {
            _externalImportState.value = current.copy(
                step = com.example.parser.ExternalImportStep.IMPORTING,
                errorMessage = null,
                currentFileIndex = 0,
                totalToImport = importable.size,
                progressText = "Checking '${targetProject.name}'..."
            )

            val existingRoutes = getRoutesForProject(targetProject)
            val targetHasPrimary = !targetProject.primaryRouteId.isNullOrBlank()
            val isTargetActive = activeManagedProject.value?.id == projectId

            var importedCount = 0
            var duplicateCount = current.files.count {
                it.status == com.example.parser.ExternalImportFileStatus.DUPLICATE_IN_BATCH
            }
            var failedCount = 0
            var firstError: String? = null

            try {
                importable.forEachIndexed { index, item ->
                    val stagedFile = item.stagedFile ?: return@forEachIndexed
                    val isDuplicate = withContext(Dispatchers.IO) {
                        com.example.parser.ExternalKmzKmlImportHandler.detectDuplicateInProject(
                            stagedFile = item,
                            projectRoutes = existingRoutes
                        )
                    }
                    if (isDuplicate) {
                        duplicateCount++
                        return@forEachIndexed
                    }

                    _externalImportState.value = _externalImportState.value?.copy(
                        currentFileIndex = index + 1,
                        progressText = "${index + 1}/${importable.size}: ${item.displayName}"
                    )

                    val activateThis = isTargetActive && !targetHasPrimary && importedCount == 0
                    val result = routeRepository.importRouteFromUri(
                        uri = Uri.fromFile(stagedFile),
                        displayName = item.displayName,
                        activateImmediately = activateThis,
                        forceNewId = true
                    )
                    if (result.isSuccess) {
                        val route = result.getOrThrow()
                        // Preserve existing Primary alignment; attachRouteToProject sets primary only if project had none.
                        centralizedProjectRepository.attachRouteToProject(
                            projectId = projectId,
                            routeId = route.id,
                            setAsPrimary = false
                        )
                        importedCount++
                    } else {
                        failedCount++
                        if (firstError == null) {
                            firstError = result.exceptionOrNull()?.message
                        }
                    }
                }

                if (importedCount > 0) {
                    recalibrateProjectAsync(projectId)
                    openProjectManagement(
                        projectId = projectId,
                        section = com.example.model.ProjectDashboardSection.KMZ_KML_MANAGEMENT
                    )
                }

                val message = when {
                    importedCount > 0 && failedCount == 0 && duplicateCount == 0 ->
                        if (importedCount == 1) "Import completed" else "Imported $importedCount files"
                    importedCount > 0 ->
                        "Imported $importedCount" +
                            (if (duplicateCount > 0) ", $duplicateCount duplicate" else "") +
                            (if (failedCount > 0) ", $failedCount failed" else "")
                    duplicateCount > 0 && failedCount == 0 -> "Duplicate file"
                    else -> firstError ?: "Invalid KMZ/KML"
                }
                val toastType = when {
                    importedCount > 0 -> ToastType.SUCCESS
                    duplicateCount > 0 && failedCount == 0 -> ToastType.WARNING
                    else -> ToastType.ERROR
                }
                showToast(message, toastType)
            } finally {
                val filesToClean = current.files
                _externalImportState.value = null
                withContext(Dispatchers.IO) {
                    com.example.parser.ExternalKmzKmlImportHandler.cleanupStagedFiles(filesToClean)
                }
            }
        }
    }


    fun importAlignmentUrlForProject(
        projectId: String,
        rawUrl: String,
        onComplete: ((Result<RouteData>) -> Unit)? = null
    ) {
        val trimmedUrl = rawUrl.trim()
        if (trimmedUrl.isEmpty()) {
            _routeImportError.value = "Please enter a Google My Maps or direct KML/KMZ URL."
            showToast("Please enter a valid KML or My Maps URL", ToastType.ERROR)
            return
        }
        if (_isImportingRoute.value) {
            showToast("Import already in progress...", ToastType.INFO)
            return
        }
        viewModelScope.launch {
            _isImportingRoute.value = true
            _routeImportError.value = null
            _routeImportStatus.value = "Downloading & parsing KML/KMZ URL..."
            try {
                val isTargetActive = activeManagedProject.value?.id == projectId
                val result = routeRepository.importRouteFromUrl(
                    rawUrl = trimmedUrl,
                    activateImmediately = isTargetActive,
                    forceNewId = true
                )
                if (result.isSuccess) {
                    val data = result.getOrThrow()
                    centralizedProjectRepository.attachRouteToProject(
                        projectId = projectId,
                        routeId = data.id,
                        setAsPrimary = true,
                        sourceUrl = trimmedUrl
                    )
                    recalibrateProjectAsync(projectId)
                    if (isTargetActive) {
                        selectedAlignmentId.value = null
                        preferencesManager.updateSelectedAlignmentId(null)
                        lastCalculatedMatchResult = null
                        progressionTracker.resetChainageFilter()
                    }
                    val msg = "Imported '${data.name}' (${data.markers.size} markers)"
                    _routeImportStatus.value = msg
                    showToast(msg, ToastType.SUCCESS)
                } else {
                    val err = result.exceptionOrNull()?.message ?: "URL import failed"
                    _routeImportStatus.value = null
                    _routeImportError.value = err
                    showToast("URL import failed: $err", ToastType.ERROR)
                }
                onComplete?.invoke(result)
            } finally {
                _isImportingRoute.value = false
            }
        }
    }

    fun replaceAlignmentForProject(
        projectId: String,
        oldRouteId: String,
        uri: Uri,
        displayName: String,
        onComplete: ((Result<RouteData>) -> Unit)? = null
    ) {
        if (_isImportingRoute.value) {
            showToast("Import already in progress...", ToastType.INFO)
            return
        }
        activeRouteImportCancelled.set(false)
        activeRouteImportJob = viewModelScope.launch {
            _isImportingRoute.value = true
            _routeImportError.value = null
            _routeImportStatus.value = "Validating replacement alignment $displayName..."
            _routeImportProgress.value = RouteImportProgress(displayName, "Reading file...", 5)
            try {
                val isTargetActive = activeManagedProject.value?.id == projectId
                val result = routeRepository.importRouteFromUri(
                    uri = uri,
                    displayName = displayName,
                    activateImmediately = isTargetActive,
                    forceNewId = true,
                    onProgress = { stage, pct ->
                        if (!activeRouteImportCancelled.get()) {
                            _routeImportProgress.value = RouteImportProgress(displayName, stage, pct)
                            _routeImportStatus.value = stage
                        }
                    },
                    isCancelled = { activeRouteImportCancelled.get() }
                )
                if (result.isSuccess) {
                    val newData = result.getOrThrow()
                    val updatedProj = centralizedProjectRepository.replaceRouteInProject(
                        projectId = projectId,
                        oldRouteId = oldRouteId,
                        newRouteId = newData.id
                    )
                    val stillReferenced = centralizedProjectRepository.projects.value
                        .any { it.associatedRouteIds.contains(oldRouteId) }
                    if (!stillReferenced) {
                        routeRepository.deleteRoute(oldRouteId)
                        offlineMapSyncManager.deleteProjectOfflineData(getApplication(), oldRouteId)
                    }
                    if (isTargetActive && updatedProj != null) {
                        applyManagedProjectToRuntime(updatedProj)
                    }
                    recalibrateProjectAsync(projectId)
                    val msg = "Replaced alignment with '${newData.fileName}' (${newData.markers.size} markers)"
                    _routeImportStatus.value = msg
                    showToast(msg, ToastType.SUCCESS)
                } else {
                    handleRouteImportFailure(result.exceptionOrNull(), "Replacement failed")
                }
                onComplete?.invoke(result)
            } catch (ce: kotlinx.coroutines.CancellationException) {
                handleRouteImportFailure(ce, "Import cancelled")
                onComplete?.invoke(Result.failure(ce))
            } finally {
                _routeImportProgress.value = null
                _isImportingRoute.value = false
                activeRouteImportJob = null
            }
        }
    }

    fun setPrimaryAlignmentForProject(projectId: String, routeId: String) {
        viewModelScope.launch {
            val updated = centralizedProjectRepository.attachRouteToProject(
                projectId = projectId,
                routeId = routeId,
                setAsPrimary = true
            )
            if (updated != null && activeManagedProject.value?.id == projectId) {
                selectedAlignmentId.value = null
                preferencesManager.updateSelectedAlignmentId(null)
                lastCalculatedMatchResult = null
                progressionTracker.resetChainageFilter()
                routeRepository.setActiveRoute(routeId)
                recalibrateProjectAsync(projectId)
                showToast("Primary alignment updated", ToastType.SUCCESS)
            } else if (updated != null) {
                recalibrateProjectAsync(projectId)
                showToast("Primary alignment set for '${updated.name}'", ToastType.INFO)
            }
        }
    }

    fun removeAlignmentFromProject(projectId: String, routeId: String) {
        viewModelScope.launch {
            val updated = centralizedProjectRepository.removeRouteFromProject(projectId, routeId)
            val stillReferenced = centralizedProjectRepository.projects.value
                .any { it.associatedRouteIds.contains(routeId) }
            if (!stillReferenced) {
                routeRepository.deleteRoute(routeId)
                offlineMapSyncManager.deleteProjectOfflineData(getApplication(), routeId)
            }
            if (updated != null && activeManagedProject.value?.id == projectId) {
                applyManagedProjectToRuntime(updated)
            }
            recalibrateProjectAsync(projectId)
            showToast("Alignment removed from project", ToastType.INFO)
        }
    }

    fun upsertProjectRoute(projectId: String, route: com.example.model.ProjectRouteRecord) {
        centralizedProjectRepository.upsertProjectRoute(projectId, route)
        showToast("Saved route '${route.name}'", ToastType.SUCCESS)
    }

    fun deleteProjectRoute(projectId: String, routeRecordId: String) {
        centralizedProjectRepository.deleteProjectRoute(projectId, routeRecordId)
        showToast("Deleted route", ToastType.INFO)
    }

    fun upsertProjectRelatedLink(projectId: String, link: com.example.model.ProjectRelatedLink) {
        centralizedProjectRepository.upsertRelatedLink(projectId, link)
        showToast("Saved link '${link.title}'", ToastType.SUCCESS)
    }

    fun deleteProjectRelatedLink(projectId: String, linkId: String) {
        centralizedProjectRepository.deleteRelatedLink(projectId, linkId)
        showToast("Deleted link", ToastType.INFO)
    }

    fun exportManagedProjectToUri(projectId: String, outputUri: Uri) {
        if (_isProjectBackupBusy.value) return
        viewModelScope.launch {
            if (activeManagedProject.value?.id == projectId) {
                captureLiveStateIntoActiveProject()
            }
            _isProjectBackupBusy.value = true
            _projectBackupProgress.value = 0.05f
            _projectBackupStatusMessage.value = "Preparing project export..."
            _lastProjectExportReport.value = null
            try {
                val res = projectPackageBackupManager.exportProjectToUri(
                    projectId = projectId,
                    outputUri = outputUri,
                    onProgress = { p, msg ->
                        _projectBackupProgress.value = p
                        _projectBackupStatusMessage.value = msg
                    }
                )
                if (res.isSuccess) {
                    val report = res.getOrThrow()
                    _lastProjectExportReport.value = report
                    val msg = "Exported '${report.projectName}' (${report.counts.alignments} alignments, ${report.counts.calibrations} calibrations, ${report.counts.totalRecords} records)"
                    showToast(msg, ToastType.SUCCESS)
                } else {
                    val err = res.exceptionOrNull()?.message ?: "Project export failed"
                    showToast(err, ToastType.ERROR)
                }
            } finally {
                _isProjectBackupBusy.value = false
                _projectBackupProgress.value = 0f
                _projectBackupStatusMessage.value = null
            }
        }
    }

    fun inspectProjectBackupUri(uri: Uri, sourceLabel: String = "Selected Project Backup") {
        if (_isProjectBackupBusy.value) return
        viewModelScope.launch {
            _isProjectBackupBusy.value = true
            _projectBackupProgress.value = 0.35f
            _projectBackupStatusMessage.value = "Validating ZIP manifest, SHA-256 checksums & KMZ files..."
            _lastProjectImportReport.value = null
            try {
                val preview = projectPackageBackupManager.inspectProjectUri(uri, sourceLabel)
                _pendingProjectImportPreview.value = preview
                if (!preview.canImport) {
                    showToast(preview.errors.firstOrNull() ?: "Invalid project backup package", ToastType.ERROR)
                }
            } finally {
                _isProjectBackupBusy.value = false
                _projectBackupProgress.value = 0f
                _projectBackupStatusMessage.value = null
            }
        }
    }

    fun confirmProjectImport(conflictMode: com.example.backup.ProjectImportConflictMode) {
        val preview = _pendingProjectImportPreview.value ?: return
        if (_isProjectBackupBusy.value) return
        viewModelScope.launch {
            _isProjectBackupBusy.value = true
            _projectBackupProgress.value = 0.1f
            _projectBackupStatusMessage.value = "Restoring project package..."
            try {
                val report = projectPackageBackupManager.importProjectFromPreview(
                    preview = preview,
                    conflictMode = conflictMode,
                    onProgress = { p, msg ->
                        _projectBackupProgress.value = p
                        _projectBackupStatusMessage.value = msg
                    }
                )
                _pendingProjectImportPreview.value = null
                _lastProjectImportReport.value = report
                if (report.success) {
                    // Refresh active project runtime ONLY if the updated project was already active
                    if (activeManagedProject.value?.id == report.restoredProjectId) {
                        centralizedProjectRepository.getProjectById(report.restoredProjectId)?.let {
                            applyManagedProjectToRuntime(it)
                        }
                    }
                    preferencesManager.executeSafeEdit {
                        preferencesManager.updateDefinedProjects(
                            centralizedProjectRepository.projects.value.map { it.toDefinedProject() }
                        )
                    }
                    showToast("Imported '${report.restoredProjectName}' successfully", ToastType.SUCCESS)
                } else {
                    showToast(report.errorMessage ?: "Project import failed", ToastType.ERROR)
                }
            } finally {
                _isProjectBackupBusy.value = false
                _projectBackupProgress.value = 0f
                _projectBackupStatusMessage.value = null
            }
        }
    }

    fun dismissProjectImportPreview() {
        _pendingProjectImportPreview.value = null
    }

    fun dismissProjectExportReport() {
        _lastProjectExportReport.value = null
    }

    fun dismissProjectImportReport() {
        _lastProjectImportReport.value = null
    }

    // Dynamic App-wide Version-Aware Beginner Guide
    val beginnerGuideManager = com.example.guide.BeginnerGuideManager(application)
    val beginnerGuideController = com.example.ui.guide.BeginnerGuideController(
        manager = beginnerGuideManager,
        scope = viewModelScope
    )

    // First-Time Launch Disclaimer & Terms of Use persistence (local-only, versioned)
    val termsOfUseManager = com.example.legal.TermsOfUseManager(application)
    val termsAcceptanceState: StateFlow<com.example.legal.TermsAcceptanceState> = termsOfUseManager.state

    fun acceptCurrentTerms() {
        termsOfUseManager.recordAcceptance(com.example.legal.TermsOfUseManager.CURRENT_TERMS_VERSION)
    }

    val localUsageAnalytics: com.example.analytics.LocalUsageAnalyticsStore by lazy {
        com.example.analytics.LocalUsageAnalyticsStore.getInstance(getApplication())
    }

    val workerTrackingClient: com.example.analytics.WorkerTrackingClient by lazy {
        com.example.analytics.WorkerTrackingClient.getInstance(getApplication())
    }

    fun onAppForegroundedForAnalytics() {
        localUsageAnalytics.onAppForegrounded(mapTabToUsageModule(_currentTab.value))
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val result = workerTrackingClient.syncOnForeground()
                if (result.hadNetworkFailure) {
                    workerTrackingClient.scheduleDeferredRetry()
                }
            }
        }
    }

    fun onAppBackgroundedForAnalytics() {
        localUsageAnalytics.onAppBackgrounded()
    }

    fun recordUsageFeatureVisited(module: com.example.analytics.CtecsFeatureModule) {
        localUsageAnalytics.onFeatureEntered(module)
    }

    fun recordUsageWeatherReportGenerated() {
        localUsageAnalytics.recordWeatherReportGenerated()
    }

    fun recordUsageExportOrScreenshot() {
        localUsageAnalytics.recordScreenshotOrPdfExport()
    }

    fun recordUsageSurveyDuration(durationMs: Long) {
        localUsageAnalytics.recordSurveyDuration(durationMs)
    }

    private fun mapTabToUsageModule(tab: AppTab): com.example.analytics.CtecsFeatureModule = when (tab) {
        AppTab.HOME -> com.example.analytics.CtecsFeatureModule.HOME
        AppTab.CAMERA -> com.example.analytics.CtecsFeatureModule.CAMERA
        AppTab.PHOTOS -> com.example.analytics.CtecsFeatureModule.GALLERY
        AppTab.PROJECTS -> com.example.analytics.CtecsFeatureModule.GPS_MINI_MAP
        AppTab.ROUTES -> com.example.analytics.CtecsFeatureModule.CHAINAGE_CALIBRATION
        AppTab.SURVEY -> com.example.analytics.CtecsFeatureModule.SURVEY
        AppTab.HIGHWAY_TOOLS -> com.example.analytics.CtecsFeatureModule.TOOLS
        AppTab.SMART_NOTES -> com.example.analytics.CtecsFeatureModule.NOTES
        AppTab.WEATHER -> com.example.analytics.CtecsFeatureModule.WEATHER
        AppTab.SETTINGS -> com.example.analytics.CtecsFeatureModule.SETTINGS
    }

    fun trackSafeTabNavigation(tab: AppTab) {
        localUsageAnalytics.onFeatureEntered(mapTabToUsageModule(tab))
    }

    override fun onCleared() {
        super.onCleared()
        unregisterUpdateNetworkRecoveryCallback()
        updateCheckJob?.cancel()
        stopLocationIfIdle()
        calibrationMatchingScope.cancel()
    }
}
