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
    CHAT("Chat"),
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
    val type: ToastType = ToastType.INFO
)

data class PendingMediaDeleteRequest(
    val intentSender: IntentSender,
    val targetPhotos: List<PhotoRecordEntity>,
    val pendingUris: List<Uri>,
    val alreadyDeletedPhotos: List<PhotoRecordEntity> = emptyList(),
    val alreadyDeletedPaths: List<String> = emptyList()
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

    val managedProjects: StateFlow<List<com.example.model.ManagedProject>> =
        centralizedProjectRepository.projects
    val activeManagedProject: StateFlow<com.example.model.ManagedProject?> =
        centralizedProjectRepository.activeProject

    sealed class ProjectManagementNavEntry {
        data object List : ProjectManagementNavEntry()
        data object Create : ProjectManagementNavEntry()
        data class Dashboard(val projectId: String) : ProjectManagementNavEntry()
        data class Section(
            val projectId: String,
            val section: com.example.model.ProjectDashboardSection
        ) : ProjectManagementNavEntry()
    }

    private val _projectManagementOriginTab = MutableStateFlow(AppTab.HOME)
    val projectManagementOriginTab: StateFlow<AppTab> = _projectManagementOriginTab.asStateFlow()

    private val _projectManagementBackStack = MutableStateFlow<List<ProjectManagementNavEntry>>(emptyList())
    val projectManagementBackStack: StateFlow<List<ProjectManagementNavEntry>> =
        _projectManagementBackStack.asStateFlow()

    private val _isCreateProjectOpen = MutableStateFlow(false)
    val isCreateProjectOpen: StateFlow<Boolean> = _isCreateProjectOpen.asStateFlow()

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
    val updateNotificationManager = com.example.update.UpdateNotificationManager(application)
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
    private val _isCheckingUpdate = MutableStateFlow(false)
    val isCheckingUpdate: StateFlow<Boolean> = _isCheckingUpdate.asStateFlow()

    private val _availableUpdate = MutableStateFlow<com.example.update.AppReleaseInfo?>(null)
    val availableUpdate: StateFlow<com.example.update.AppReleaseInfo?> = _availableUpdate.asStateFlow()

    private val _isDownloadingUpdate = MutableStateFlow(false)
    val isDownloadingUpdate: StateFlow<Boolean> = _isDownloadingUpdate.asStateFlow()

    private val _updateDownloadProgress = MutableStateFlow(0f)
    val updateDownloadProgress: StateFlow<Float> = _updateDownloadProgress.asStateFlow()

    private val _showWhatsNewDialog = MutableStateFlow(false)
    val showWhatsNewDialog: StateFlow<Boolean> = _showWhatsNewDialog.asStateFlow()

    private val _whatsNewFeatures = MutableStateFlow<List<com.example.update.WhatsNewFeature>>(
        com.example.update.WhatsNewManager.getLatestFeaturesForChannel(
            com.example.update.AppReleaseChannel.current()
        )
    )
    val whatsNewFeatures: StateFlow<List<com.example.update.WhatsNewFeature>> = _whatsNewFeatures.asStateFlow()

    private val _uiMessages = MutableSharedFlow<UiMessage>()
    val uiMessages: SharedFlow<UiMessage> = _uiMessages.asSharedFlow()

    private val _toastMessage = MutableStateFlow<ToastMessage?>(null)
    val toastMessage: StateFlow<ToastMessage?> = _toastMessage.asStateFlow()

    fun showToast(message: String, type: ToastType = ToastType.INFO) {
        _toastMessage.value = ToastMessage(message = message, type = type)
    }

    fun showSuccess(message: String) {
        showToast(message, ToastType.SUCCESS)
    }

    fun clearToast() {
        _toastMessage.value = null
    }

    // Automatic Settings Persistence & Animated Confirmation Coordinator
    val settingsAutoSaveCoordinator = com.example.settings.SettingsAutoSaveCoordinator(
        scope = viewModelScope,
        persistenceScope = PreferencesManager.persistenceScope
    )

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
    private val projectProfileMutationLock = Any()
    private var projectProfileWriteVersion: Long = 0L
    private var projectProfileFlushedVersion: Long = 0L

    private val _projectProfile = MutableStateFlow(preferencesManager.getInitialProjectProfile())
    val projectProfile: StateFlow<ProjectProfile> = _projectProfile.asStateFlow()

    val definedProjects: StateFlow<List<DefinedProject>> = preferencesManager.definedProjectsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = preferencesManager.getInitialDefinedProjects()
    )

    private val overlayConfigMutationLock = Any()
    private var overlayConfigWriteVersion: Long = 0L
    private var overlayConfigFlushedVersion: Long = 0L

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

    fun updateGalleryPrefs(viewMode: String? = null, sortOption: String? = null, groupOption: String? = null) {
        val signature = listOf(
            viewMode ?: galleryViewMode.value,
            sortOption ?: gallerySortOption.value,
            groupOption ?: galleryGroupOption.value
        ).hashCode()
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "gallery_prefs",
            sectionKey = "storage",
            valueSignature = signature
        ) {
            preferencesManager.executeSafeEdit {
                preferencesManager.updateGalleryPreferences(viewMode, sortOption, groupOption)
            }
        }
    }

    private val themeModeMutationLock = Any()
    private var themeModeWriteVersion: Long = 0L
    private var themeModeFlushedVersion: Long = 0L

    private val _themeMode = MutableStateFlow(preferencesManager.getInitialThemeMode())
    val themeMode: StateFlow<String> = _themeMode.asStateFlow()

    init {
        settingsAutoSaveCoordinator.seedPersistedSignature("theme_mode", _themeMode.value.trim().lowercase().hashCode())
        viewModelScope.launch {
            preferencesManager.themeModeFlow.collect { savedMode ->
                val accepted = synchronized(themeModeMutationLock) {
                    if (themeModeFlushedVersion == themeModeWriteVersion) {
                        _themeMode.value = savedMode
                        true
                    } else {
                        false
                    }
                }
                if (accepted) {
                    settingsAutoSaveCoordinator.updateCommittedSignature(
                        "theme_mode",
                        savedMode.trim().lowercase().hashCode()
                    )
                }
            }
        }
        viewModelScope.launch {
            preferencesManager.overlayConfigFlow.collect { savedOverlay ->
                val accepted = synchronized(overlayConfigMutationLock) {
                    if (overlayConfigFlushedVersion == overlayConfigWriteVersion) {
                        _overlayConfig.value = savedOverlay
                        true
                    } else {
                        false
                    }
                }
                if (accepted) {
                    settingsAutoSaveCoordinator.updateCommittedSignature("overlay_config", savedOverlay.hashCode())
                }
            }
        }
    }

    fun setThemeMode(mode: String) {
        val normalized = mode.trim().lowercase()
        synchronized(themeModeMutationLock) {
            themeModeWriteVersion += 1L
            _themeMode.value = normalized
        }
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "theme_mode",
            sectionKey = "appearance",
            valueSignature = normalized.hashCode()
        ) {
            preferencesManager.executeSafeEdit {
                val (targetVersion, targetMode) = synchronized(themeModeMutationLock) {
                    if (themeModeWriteVersion <= themeModeFlushedVersion) return@executeSafeEdit
                    themeModeWriteVersion to _themeMode.value
                }
                preferencesManager.updateThemeMode(targetMode)
                synchronized(themeModeMutationLock) {
                    if (targetVersion > themeModeFlushedVersion) {
                        themeModeFlushedVersion = targetVersion
                    }
                }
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
        settingsAutoSaveCoordinator.updateCommittedSignature("weather_intelligence", defaults.hashCode())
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

    fun refreshWeather(force: Boolean = true) {
        viewModelScope.launch(Dispatchers.IO) {
            val pt = locationTracker.locationState.value.point ?: _lastValidLocation.value
            val locName = _currentLocationName.value.ifBlank { overlayConfig.value.lastDetectedLocationName }
            val ttlMs = weatherIntelligenceSettings.value.autoRefreshIntervalMinutes.toLong() * 60_000L
            val updated = weatherRepository.refreshForLocation(
                point = pt,
                resolvedLocationName = locName,
                forceRefresh = force,
                cacheTtlMs = ttlMs
            )
            val bundle = weatherRepository.forecastBundle.value
            if (bundle != null) {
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

    fun setMapType(type: String) {
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "map_type",
            sectionKey = "offline_maps",
            valueSignature = type.lowercase().hashCode()
        ) {
            preferencesManager.executeSafeEdit {
                preferencesManager.updateMapType(type)
            }
        }
        viewModelScope.launch {
            val label = if (type.equals("satellite", ignoreCase = true)) "Satellite" else "Standard (Street)"
            _uiMessages.emit(UiMessage.Info("Map Type: $label"))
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
        when (style) {
            MiniMapStyle.STANDARD -> {
                settingsAutoSaveCoordinator.updateCommittedSignature("map_type", "standard".hashCode())
                settingsAutoSaveCoordinator.updateCommittedSignature("map_theme", "system".hashCode())
            }
            MiniMapStyle.SATELLITE -> {
                settingsAutoSaveCoordinator.updateCommittedSignature("map_type", "satellite".hashCode())
            }
            MiniMapStyle.DARK -> {
                settingsAutoSaveCoordinator.updateCommittedSignature("map_type", "standard".hashCode())
                settingsAutoSaveCoordinator.updateCommittedSignature("map_theme", "dark".hashCode())
            }
            MiniMapStyle.LIGHT -> {
                settingsAutoSaveCoordinator.updateCommittedSignature("map_type", "standard".hashCode())
                settingsAutoSaveCoordinator.updateCommittedSignature("map_theme", "light".hashCode())
            }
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
        val navCfg = _navigationNotificationSettings.value

        // Dedicated KM Stone Monitoring Foreground Service
        val kmStoneServiceActive = com.example.navigation.KmStoneMonitoringForegroundService
            .shouldServiceStayActive(alertCfg, hasRoute)
        com.example.navigation.KmStoneMonitoringForegroundService.syncServiceState(
            getApplication(),
            kmStoneServiceActive
        )

        // Navigation Notification Foreground Service (only runs when Navigation Notification itself is enabled,
        // preventing redundant dual monitoring services when KM Stone Monitoring service is active or disabled)
        LockScreenNavigationService.syncServiceState(getApplication(), navCfg.enabled)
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
        settingsAutoSaveCoordinator.updateCommittedSignature("map_type", "standard".hashCode())
        settingsAutoSaveCoordinator.updateCommittedSignature("map_theme", "system".hashCode())
        preferencesManager.launchSafeEdit {
            preferencesManager.updateMapType("standard")
            preferencesManager.updateMapTheme("system")
        }
        showToast("Screensaver settings reset to defaults", ToastType.SUCCESS)
    }

    private val cameraSettingsMutationLock = Any()
    private var cameraSettingsWriteVersion: Long = 0L
    private var cameraSettingsFlushedVersion: Long = 0L

    private val _cameraSettings = MutableStateFlow(preferencesManager.getInitialCameraSettings())
    val cameraSettings: StateFlow<com.example.model.CameraSettings> = _cameraSettings.asStateFlow()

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

    val savedCustomChainages: StateFlow<List<String>> = preferencesManager.savedCustomChainagesFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = preferencesManager.getInitialSavedCustomChainages()
    )

    // Manual KMZ/KML Chainage Calibrations (±2 km coverage per route & alignment)
    private val _kmzCalibrationsMap = MutableStateFlow(preferencesManager.getInitialKmzCalibrations())
    val kmzCalibrationsMap: StateFlow<Map<String, KmzManualCalibration>> = _kmzCalibrationsMap.asStateFlow()

    // Authoritative manual Active/Inactive control & primary reference ID for the active project
    private val _isPrimaryKmzCalibrationActive = MutableStateFlow(preferencesManager.getInitialPrimaryKmzCalibrationActive())
    val isPrimaryKmzCalibrationActive: StateFlow<Boolean> = _isPrimaryKmzCalibrationActive.asStateFlow()

    private val _primaryKmzCalibrationId = MutableStateFlow<String?>(preferencesManager.getInitialPrimaryKmzCalibrationId())
    val primaryKmzCalibrationId: StateFlow<String?> = _primaryKmzCalibrationId.asStateFlow()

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
    private var manualDirectionInactivityJob: Job? = null

    val selectedAlignmentId = MutableStateFlow<String?>(preferencesManager.getInitialSelectedAlignmentId())
    @Volatile
    private var lastCalculatedMatchResult: ChainageMatchResult? = null

    fun selectAlignment(alignmentId: String?) {
        selectedAlignmentId.value = alignmentId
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

    private val _chainageCardRefreshState = MutableStateFlow(ChainageCardRefreshState.IDLE)
    val chainageCardRefreshState: StateFlow<ChainageCardRefreshState> = _chainageCardRefreshState.asStateFlow()
    private var homeChainageRefreshJob: Job? = null

    private var stableCalibrationSampleCount: Int = 0
    private var lastStableSampleRouteId: String? = null
    private var lastStableSampleAlignmentId: String? = null
    private var lastStableSampleTimestampMs: Long = 0L

    private fun resolveActiveKmzCalibrationSnapshot(
        route: RouteData? = activeRouteData.value,
        calibrations: Map<String, KmzManualCalibration> = _kmzCalibrationsMap.value,
        match: ChainageMatchResult = _autoMatchStateFlow.value
    ): KmzManualCalibration? {
        if (route == null) return null
        val effRoute = selectedAlignmentId.value?.let { route.copy(selectedAlignmentId = it) } ?: route
        val currentDist = match.distanceAlongAlignmentMetres
            .takeIf { match.confidence != com.example.model.MatchConfidence.NO_MATCH }
        return KmzCalibrationEngine.findCalibrationForMatch(
            calibrations = calibrations,
            routeData = effRoute,
            matchedAlignmentId = match.matchedAlignmentId,
            matchedAlignmentName = match.matchedAlignmentName,
            currentDistanceAlongMetres = currentDist,
            isCalibrationActive = _isPrimaryKmzCalibrationActive.value,
            primaryCalibrationId = _primaryKmzCalibrationId.value,
            activeProjectId = activeManagedProject.value?.id
        ).first
    }

    private fun resolveRouteKmzCalibrationsListSnapshot(
        route: RouteData? = activeRouteData.value,
        calibrations: Map<String, KmzManualCalibration> = _kmzCalibrationsMap.value
    ): List<KmzManualCalibration> {
        val primaryId = _primaryKmzCalibrationId.value
        val base = if (route == null) {
            calibrations.values
                .distinctBy { it.id }
                .sortedByDescending { it.updatedAtMs }
        } else {
            KmzCalibrationEngine.listCalibrationsForRoute(
                calibrations = calibrations,
                routeId = route.id
            )
        }
        return base.sortedWith(
            compareByDescending<KmzManualCalibration> { it.id == primaryId || it.isPrimary }
                .thenByDescending { it.updatedAtMs }
        )
    }

    private val _activeKmzCalibration = MutableStateFlow<KmzManualCalibration?>(
        resolveActiveKmzCalibrationSnapshot()
    )
    val activeKmzCalibration: StateFlow<KmzManualCalibration?> = _activeKmzCalibration.asStateFlow()

    private val _routeKmzCalibrationsList = MutableStateFlow<List<KmzManualCalibration>>(
        resolveRouteKmzCalibrationsListSnapshot()
    )
    val routeKmzCalibrationsList: StateFlow<List<KmzManualCalibration>> = _routeKmzCalibrationsList.asStateFlow()

    private val _hasSavedKmzCalibration = MutableStateFlow(
        _kmzCalibrationsMap.value.isNotEmpty()
    )
    val hasSavedKmzCalibration: StateFlow<Boolean> = _hasSavedKmzCalibration.asStateFlow()

    private val _isPrimaryCalibrationEffectiveActive = MutableStateFlow(
        _isPrimaryKmzCalibrationActive.value && _kmzCalibrationsMap.value.isNotEmpty()
    )
    val isPrimaryCalibrationEffectiveActive: StateFlow<Boolean> = _isPrimaryCalibrationEffectiveActive.asStateFlow()

    private fun syncKmzCalibrationDerivedState(
        route: RouteData? = activeRouteData.value,
        calibrations: Map<String, KmzManualCalibration> = _kmzCalibrationsMap.value,
        match: ChainageMatchResult = _autoMatchStateFlow.value
    ) {
        val activeCal = resolveActiveKmzCalibrationSnapshot(route, calibrations, match)
        val routeList = resolveRouteKmzCalibrationsListSnapshot(route, calibrations)
        val hasSaved = routeList.isNotEmpty() || activeCal != null || calibrations.isNotEmpty()
        _activeKmzCalibration.value = activeCal
        _routeKmzCalibrationsList.value = routeList
        _hasSavedKmzCalibration.value = hasSaved
        _isPrimaryCalibrationEffectiveActive.value = hasSaved && _isPrimaryKmzCalibrationActive.value
        CtecsNavigationTelemetryHub.updateTelemetry(
            kmzCalibrations = calibrations,
            isPrimaryKmzCalibrationActive = _isPrimaryKmzCalibrationActive.value,
            primaryKmzCalibrationId = _primaryKmzCalibrationId.value,
            updatePrimaryCalibrationId = true
        )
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
        return KmzCalibrationEngine.applyCalibrationToMatchResult(
            kmzMatch = normalizedMatch,
            routeData = route,
            calibrations = calibrations,
            isCalibrationActive = _isPrimaryKmzCalibrationActive.value,
            primaryCalibrationId = _primaryKmzCalibrationId.value,
            activeProjectId = activeManagedProject.value?.id
        )
    }

    private fun maybePersistLastReliableSnapshot(route: RouteData, result: ChainageMatchResult) {
        val ch = result.chainage ?: return
        if (result.isUncertain || result.confidence == com.example.model.MatchConfidence.NO_MATCH) return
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
                detectedSide = result.detectedSide.ifBlank { "RHS" },
                sourceName = result.source.name,
                timestampMs = result.timestamp.takeIf { it > 0L } ?: System.currentTimeMillis()
            )
            preferencesManager.launchSafeEdit {
                preferencesManager.updateLastReliableChainageSnapshot(snapshot)
            }
        }
    }

    private fun computeAutoMatchForState(
        loc: LocationState,
        route: RouteData?,
        calibrations: Map<String, KmzManualCalibration>
    ): ChainageMatchResult {
        // Tier 4 fallback if no GPS fix — retain active calibrated chainage during temporary GPS loss
        if (loc.point == null) {
            val prevMatch = lastCalculatedMatchResult
            if (route != null &&
                _isPrimaryKmzCalibrationActive.value &&
                prevMatch != null &&
                prevMatch.source == ChainageSource.CUSTOM_CORRECTION &&
                prevMatch.chainage != null
            ) {
                return prevMatch.copy(
                    isUncertain = true,
                    gpsAccuracy = if (loc.accuracy > 0f) loc.accuracy else prevMatch.gpsAccuracy,
                    timestamp = if (loc.lastFixTime > 0L) loc.lastFixTime else System.currentTimeMillis()
                )
            }
            val baseNoGps = ChainageMatchResult.noRoute(loc.accuracy).copy(
                source = ChainageSource.GPS,
                timestamp = if (loc.lastFixTime > 0L) loc.lastFixTime else System.currentTimeMillis()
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
                statusMessage = "No route loaded (GPS Active)",
                timestamp = if (loc.lastFixTime > 0L) loc.lastFixTime else System.currentTimeMillis(),
                source = ChainageSource.GPS
            )
            val dirState = evaluateAndPublishSmartDirection(loc, baseNoRoute, null)
            return baseNoRoute.copy(
                detectedSide = dirState.confirmedSide ?: "Unknown",
                smartDirectionState = dirState
            )
        }

        // Calculate original KMZ alignment match with precision nearest-segment & continuity
        val kmzMatch = ChainageMatcher.match(
            gpsPoint = loc.point,
            gpsAccuracy = loc.accuracy,
            bearing = loc.bearing,
            routeData = route,
            previousResult = lastCalculatedMatchResult,
            fixTimeMs = loc.lastFixTime
        )

        val rawKmzChainage = kmzMatch.chainage

        if (kmzMatch.confidence == com.example.model.MatchConfidence.NO_MATCH || rawKmzChainage == null) {
            val stabilized = progressionTracker.processResult(kmzMatch, route.id)
            val dirState = evaluateAndPublishSmartDirection(loc, stabilized, route)
            val enrichedNoMatch = stabilized.copy(
                detectedSide = dirState.confirmedSide ?: "Unknown",
                smartDirectionState = dirState,
                source = ChainageSource.GPS,
                rawUncorrectedChainage = null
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

        val stabilized = progressionTracker.processResult(finalResult, route.id)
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
                fixTimeMs = loc.lastFixTime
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
            val recoveredStabilized = progressionTracker.processResult(preRecovered, route.id)
            val recoveredDir = evaluateAndPublishSmartDirection(loc, recoveredStabilized, route)
            val enrichedRecovered = recoveredStabilized.copy(
                detectedSide = recoveredDir.confirmedSide ?: "Unknown",
                smartDirectionState = recoveredDir
            )
            lastCalculatedMatchResult = enrichedRecovered
            _autoMatchStateFlow.value = enrichedRecovered
            maybePersistLastReliableSnapshot(route, enrichedRecovered)
            return enrichedRecovered
        }

        // Track consecutive stable GPS samples for the Smart Calibration Suggestion Engine
        val isReliableEligibleFix = loc.point != null &&
            loc.accuracy in 0.01f..KmzCalibrationEngine.MAX_SUGGESTION_GPS_ACCURACY_METRES &&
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
            smartDirectionState = dirState
        )
        lastCalculatedMatchResult = enrichedResult
        maybePersistLastReliableSnapshot(route, enrichedResult)
        return enrichedResult
    }

    /**
     * Runs the single shared [com.example.navigation.SmartDirectionManager], publishes the result
     * to [CtecsNavigationTelemetryHub], updates in-memory profile & active survey road side ONLY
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
            synchronized(projectProfileMutationLock) {
                if (_projectProfile.value.roadSide != detectedEnum) {
                    _projectProfile.update { it.copy(roadSide = detectedEnum) }
                }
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
                _isPrimaryKmzCalibrationActive
            ) { loc, route, calibrations, _, _ ->
                val res = computeAutoMatchForState(loc, route, calibrations)
                syncKmzCalibrationDerivedState(route, calibrations, res)
                res
            }.conflate().collect { result ->
                _autoMatchStateFlow.value = result
                syncKmzCalibrationDerivedState(match = result)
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
            val currentLive = _liveManualCalibration.value
            val sameAnchorSession = currentLive.isActive &&
                currentLive.mode == calCommand.mode &&
                currentLive.anchorChainageMetres == calCommand.anchorChainageMetres &&
                currentLive.anchorTimestampMs == calCommand.anchorTimestampMs
            val workingCal = if (sameAnchorSession) currentLive else calCommand
            val nowMs = System.currentTimeMillis()
            val resolution = progressionTracker.processWithManualCalibration(
                autoResult = autoResult,
                locationState = locationTracker.locationState.value,
                routeData = activeRouteData.value,
                calibration = workingCal,
                nowMs = nowMs
            )
            _liveManualCalibration.value = resolution.updatedCalibration
            val activeChainage = resolution.matchResult.chainage
            if (activeChainage != null) {
                _manualChainage.value = activeChainage
                _manualChainageText.value = activeChainage.format()
            }
            val newMetres = resolution.updatedCalibration.currentChainageMetres
            val newCalibrated = resolution.updatedCalibration.isDynamicAnchorCalibrated
            val shouldPersist = resolution.calibrationChangedSignificantly && (
                newCalibrated != lastPersistedManualCalibrated ||
                    lastPersistedManualMetres == null ||
                    (newMetres != null && kotlin.math.abs(newMetres - (lastPersistedManualMetres ?: newMetres)) >= 5L)
                )
            if (shouldPersist) {
                lastPersistedManualMetres = newMetres
                lastPersistedManualCalibrated = newCalibrated
                val snapshotToPersist = resolution.updatedCalibration
                preferencesManager.launchSafeEdit {
                    preferencesManager.updateManualChainageCalibration(snapshotToPersist)
                }
            }
            resolution.matchResult
        } else {
            autoResult
        }
    }.stateIn(
        scope = calibrationMatchingScope,
        started = SharingStarted.Eagerly,
        initialValue = if (initialManualCalibration.isActive && initialManualCalibration.effectiveCurrentMetres != null) {
            val initCh = Chainage(initialManualCalibration.effectiveCurrentMetres!!)
            ChainageMatchResult.manual(
                chainage = initCh,
                customText = initCh.format()
            ).copy(
                manualChainageMode = initialManualCalibration.mode,
                travelDirection = initialManualCalibration.travelDirection,
                manualCalibrationAnchorMetres = initialManualCalibration.anchorChainageMetres,
                manualCalibrationOffsetMetres = initialManualCalibration.computedOffsetMetres,
                isManualCalibrationPendingGps = initialManualCalibration.mode == com.example.model.ManualChainageMode.DYNAMIC_CORRECTION &&
                    !initialManualCalibration.isDynamicAnchorCalibrated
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
    private val _isFlashOn = MutableStateFlow(preferencesManager.getInitialIsFlashOn())
    val isFlashOn: StateFlow<Boolean> = _isFlashOn.asStateFlow()

    private val _isFrontCamera = MutableStateFlow(preferencesManager.getInitialIsFrontCamera())
    val isFrontCamera: StateFlow<Boolean> = _isFrontCamera.asStateFlow()

    private val _isCapturing = MutableStateFlow(false)
    val isCapturing: StateFlow<Boolean> = _isCapturing.asStateFlow()

    private val _lastCapturedPhoto = MutableStateFlow<PhotoRecordEntity?>(null)
    val lastCapturedPhoto: StateFlow<PhotoRecordEntity?> = _lastCapturedPhoto.asStateFlow()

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
                val accepted = synchronized(projectProfileMutationLock) {
                    if (projectProfileFlushedVersion == projectProfileWriteVersion) {
                        _projectProfile.value = savedProfile
                        true
                    } else {
                        false
                    }
                }
                if (accepted) {
                    settingsAutoSaveCoordinator.updateCommittedSignature("project_profile", savedProfile.hashCode())
                }
            }
        }

        // Synchronize authoritative in-memory CameraSettings with persisted DataStore preferences
        viewModelScope.launch {
            preferencesManager.cameraSettingsFlow.collect { savedCamera ->
                val accepted = synchronized(cameraSettingsMutationLock) {
                    if (cameraSettingsFlushedVersion == cameraSettingsWriteVersion) {
                        _cameraSettings.value = savedCamera
                        true
                    } else {
                        false
                    }
                }
                if (accepted) {
                    settingsAutoSaveCoordinator.updateCommittedSignature("camera_settings", savedCamera.hashCode())
                }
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

        // Track active Camera or Survey recording so KM Stone alerts never interrupt recording
        viewModelScope.launch {
            combine(_isRecording, surveyManager.activeSession) { isRec, surveySession ->
                val isSurveyActive = surveySession != null &&
                    surveySession.status == com.example.survey.model.SurveyStatus.RECORDING
                isRec || isSurveyActive
            }.distinctUntilChanged().collect { recordingActive ->
                CtecsNavigationTelemetryHub.updateTelemetry(isCameraOrSurveyRecording = recordingActive)
            }
        }

        // Mirror live chainage, route, project, compass, and clock format into shared Navigation Hub
        viewModelScope.launch {
            liveMatchResult.collect { match ->
                CtecsNavigationTelemetryHub.updateTelemetry(matchResult = match)
            }
        }
        viewModelScope.launch {
            activeRouteData.collect { route ->
                lastCalculatedMatchResult = null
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
                    detectedSide = initialDirState.confirmedSide ?: current.detectedSide,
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

        // Evaluate KM Stone Arrival Alerts & update Home-Screen Widgets on GPS/Chainage changes
        viewModelScope.launch(Dispatchers.Default) {
            combine(
                locationTracker.locationState,
                liveMatchResult,
                activeRouteData,
                _projectProfile,
                _kmStoneAlertSettings
            ) { loc, match, route, profile, alertSettings ->
                if (!CtecsNavigationTelemetryHub.isServiceRunning.value &&
                    !CtecsNavigationTelemetryHub.isKmStoneServiceRunning.value
                ) {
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
                                isRecordingActive = CtecsNavigationTelemetryHub.isCameraOrSurveyRecording.value
                            )
                        }
                    }
                }
                Unit
            }.collect {
                com.example.widget.CtecsWidgetUpdater.updateAllWidgets(getApplication())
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
                    _manualChainageText.value = ch?.format()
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

        // Fast non-blocking location update collector for Survey & Chainage
        viewModelScope.launch {
            locationTracker.locationState.collect { state ->
                val pt = state.point
                if (pt != null) {
                    val syncedMatch = liveMatchResult.value
                    val centralizedMetres = syncedMatch.chainage?.metres?.takeIf {
                        syncedMatch.confidence != com.example.model.MatchConfidence.NO_MATCH &&
                            !syncedMatch.isUncertain &&
                            (syncedMatch.source == ChainageSource.CUSTOM_CORRECTION ||
                                syncedMatch.source == ChainageSource.KMZ ||
                                syncedMatch.source == ChainageSource.MANUAL)
                    }
                    surveyManager.processLocationUpdate(
                        point = pt,
                        accuracy = state.accuracy,
                        speedMps = state.speed ?: 0f,
                        bearing = state.bearing ?: 0f,
                        centralizedChainageMetres = centralizedMetres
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
            locationTracker.locationState.collect { state ->
                val pt = state.point ?: return@collect
                val now = System.currentTimeMillis()
                val moved = lastGeocodedPt?.let { com.example.geo.GeoUtils.distanceMetres(it, pt) } ?: Double.MAX_VALUE
                if (moved >= 45.0 || (now - lastGeocodedTimeMs) >= 15_000L || _currentLocationName.value.isBlank()) {
                    lastGeocodedPt = pt
                    lastGeocodedTimeMs = now
                    val name = com.example.location.LocationNameResolver.resolveLocationName(
                        context = getApplication(),
                        latitude = pt.latitude,
                        longitude = pt.longitude
                    )
                    if (name.isNotBlank() && name != _currentLocationName.value) {
                        _currentLocationName.value = name
                        preferencesManager.updateLastDetectedLocationName(name)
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

        // Periodic Location & Chainage Stream Health Watchdog (recovers stalled GPS callbacks without app restart)
        viewModelScope.launch(Dispatchers.Default) {
            while (true) {
                kotlinx.coroutines.delay(5_000L)
                locationTracker.checkAndRecoverIfStale(8_000L)
            }
        }

        // Check if What's New should be shown for newly installed/updated version
        viewModelScope.launch {
            if (whatsNewManager.shouldShowWhatsNewOnLaunch()) {
                _showWhatsNewDialog.value = true
            }
        }

        // Silent background check for updates (deferred after startup & throttled to once every 12 hours)
        viewModelScope.launch {
            kotlinx.coroutines.delay(4_000L)
            if (appUpdateManager.shouldRunAutomaticCheck()) {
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
                        kmStoneAlertSettings = _kmStoneAlertSettings.value
                    )
                }
            )
        )
    }

    fun checkForAppUpdate(isManual: Boolean = false) {
        viewModelScope.launch {
            _isCheckingUpdate.value = true
            val currentChannel = com.example.update.AppReleaseChannel.current()
            val result = appUpdateManager.checkForUpdate(currentChannel, isManual = isManual)
            _isCheckingUpdate.value = false

            if (result.isSuccess) {
                val info = result.getOrNull()
                if (info != null && info.isUpdateAvailable) {
                    _availableUpdate.value = info
                    // Post Android device notification (automatically deduplicated per release tag)
                    updateNotificationManager.notifyUpdateAvailable(info)
                    // Also parse dynamic what's new from sanitized release notes
                    val dynamicFeatures = whatsNewManager.parseReleaseNotesToFeatures(info.releaseNotes)
                    _whatsNewFeatures.value = dynamicFeatures
                } else if (isManual) {
                    val msg = "You are using the latest ${currentChannel.label} version of Ctecs (v${com.example.BuildConfig.VERSION_NAME})"
                    _uiMessages.emit(UiMessage.Info(msg))
                    showToast(msg, ToastType.SUCCESS)
                }
            } else if (isManual) {
                val err = result.exceptionOrNull()?.message ?: "Check failed"
                _uiMessages.emit(UiMessage.Error("Update check: $err"))
                showToast("Update check: $err", ToastType.ERROR)
            }
        }
    }

    fun handleUpdateNotificationAction(tagName: String? = null) {
        updateNotificationManager.cancelNotification()
        val existing = _availableUpdate.value
        if (existing != null && existing.isUpdateAvailable &&
            (tagName.isNullOrBlank() || existing.tagName.equals(tagName, ignoreCase = true))
        ) {
            downloadAndInstallUpdate()
        } else {
            checkForAppUpdate(isManual = true)
        }
    }

    fun downloadAndInstallUpdate() {
        val info = _availableUpdate.value ?: return
        val url = info.apkDownloadUrl ?: return
        updateNotificationManager.cancelNotification()

        viewModelScope.launch {
            _isDownloadingUpdate.value = true
            _updateDownloadProgress.value = 0f

            val fileName = "Ctecs-${info.tagName}.apk"
            val result = appUpdateManager.downloadApk(url, fileName) { progress ->
                _updateDownloadProgress.value = progress
            }
            _isDownloadingUpdate.value = false

            if (result.isSuccess) {
                val apkFile = result.getOrNull()
                if (apkFile != null) {
                    _availableUpdate.value = null
                    appUpdateManager.installApk(apkFile)
                    _uiMessages.emit(UiMessage.Success("Update downloaded. Starting installer..."))
                }
            } else {
                val err = result.exceptionOrNull()?.message ?: "Download failed"
                _uiMessages.emit(UiMessage.Error("Failed to download update: $err"))
            }
        }
    }

    fun dismissUpdateDialog() {
        _availableUpdate.value?.let { info ->
            if (info.tagName.isNotBlank()) {
                updateNotificationManager.markTagDismissed(info.tagName)
            }
        }
        updateNotificationManager.cancelNotification()
        _availableUpdate.value = null
    }

    fun openWhatsNew() {
        _showWhatsNewDialog.value = true
    }

    fun dismissWhatsNew() {
        viewModelScope.launch {
            whatsNewManager.markCurrentVersionAsSeen()
            _showWhatsNewDialog.value = false
        }
    }

    fun setTab(tab: AppTab) {
        val previous = _currentTab.value
        val enteringProjects = (tab == AppTab.PROJECTS || tab == AppTab.ROUTES) &&
            previous != AppTab.PROJECTS && previous != AppTab.ROUTES
        if (enteringProjects) {
            _projectManagementOriginTab.value = previous
            if (_projectManagementBackStack.value.isEmpty()) {
                val activeId = activeManagedProject.value?.id
                val initialStack = if (tab == AppTab.ROUTES && activeId != null) {
                    listOf(ProjectManagementNavEntry.Section(activeId, com.example.model.ProjectDashboardSection.ROUTES))
                } else {
                    listOf(ProjectManagementNavEntry.List)
                }
                applyProjectManagementStack(initialStack)
            }
        }
        _currentTab.value = tab
        locationTracker.setHighFrequencyMode(tab == AppTab.CAMERA || tab == AppTab.SURVEY)
    }

    fun toggleFlash() {
        val next = !_isFlashOn.value
        _isFlashOn.value = next
        preferencesManager.launchSafeEdit {
            preferencesManager.updateIsFlashOn(next)
        }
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
        val parsed = Chainage.parse(trimmed)
        if (parsed == null) {
            viewModelScope.launch {
                _uiMessages.emit(UiMessage.Error("Invalid chainage format. Use e.g. 174+250, 198+880, or 200000"))
                showToast("Invalid chainage format (e.g. 174+250 or 198+880)", ToastType.ERROR)
            }
            return
        }
        val formatted = parsed.format()
        val nowMs = System.currentTimeMillis()
        val newCal = progressionTracker.establishManualCalibration(
            enteredChainage = parsed,
            mode = mode,
            currentAutoResult = _autoMatchStateFlow.value,
            locationState = locationTracker.locationState.value,
            routeId = activeRouteData.value?.id,
            nowMs = nowMs
        )
        _manualChainage.value = parsed
        _manualChainageText.value = formatted
        _liveManualCalibration.value = newCal
        _manualCalibrationCommand.value = newCal
        lastPersistedManualMetres = newCal.currentChainageMetres
        lastPersistedManualCalibrated = newCal.isDynamicAnchorCalibrated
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
            preferencesManager.updateManualChainageCalibration(newCal)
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
            _liveManualCalibration.value = updatedInactive
            _manualCalibrationCommand.value = updatedInactive
            preferencesManager.launchSafeEdit {
                preferencesManager.updateManualChainageCalibration(updatedInactive)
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
        _liveManualCalibration.value = switched
        _manualCalibrationCommand.value = switched
        switched.effectiveCurrentMetres?.let { metres ->
            val ch = Chainage(metres)
            _manualChainage.value = ch
            _manualChainageText.value = ch.format()
        }
        lastPersistedManualMetres = switched.currentChainageMetres
        lastPersistedManualCalibrated = switched.isDynamicAnchorCalibrated
        preferencesManager.launchSafeEdit {
            preferencesManager.updateManualChainageCalibration(switched)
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
        val preservedMode = _liveManualCalibration.value.mode
        val cleared = com.example.model.ManualChainageCalibrationState.inactive(preservedMode)
        _manualChainage.value = null
        _manualChainageText.value = null
        _liveManualCalibration.value = cleared
        _manualCalibrationCommand.value = cleared
        lastPersistedManualMetres = null
        lastPersistedManualCalibrated = false
        progressionTracker.resetManualProgressionSession()
        _showManualChainageDialog.value = false
        preferencesManager.launchSafeEdit {
            preferencesManager.updateManualChainageCalibration(cleared)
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

    /**
     * Applies a single-reference manual KMZ/KML calibration (Offset = Manual Reference - Original KMZ/KML Chainage)
     * scoped to ±2,000 m along the selected road alignment, replacing any previous calibration on that alignment.
     * Preserves manual LHS/RHS lock and never modifies or deletes KMZ/KML files.
     */
    fun applyManualKmzCalibration(
        manualReferenceInput: String,
        originalKmzMetresOverride: Long? = null,
        gpsPointOverride: GeoPoint? = null,
        alignmentIdOverride: String? = null,
        onResult: ((Boolean, String) -> Unit)? = null
    ) {
        val baseRoute = activeRouteData.value
        if (baseRoute == null) {
            val msg = "Import or select a KMZ/KML alignment before calibrating."
            showToast(msg, ToastType.WARNING)
            onResult?.invoke(false, msg)
            return
        }

        val (parsedManualRef, parseErr) = KmzCalibrationEngine.parseManualReferenceChainage(manualReferenceInput)
        if (parsedManualRef == null || parseErr != null) {
            val msg = parseErr ?: "Invalid manual reference chainage."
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

        val resolvedOriginalKmzMetres: Long? = originalKmzMetresOverride
            ?: currentAuto.rawUncorrectedChainage?.metres?.takeIf {
                currentAuto.confidence != com.example.model.MatchConfidence.NO_MATCH
            }
            ?: currentAuto.chainage?.metres?.takeIf {
                currentAuto.confidence != com.example.model.MatchConfidence.NO_MATCH &&
                    (currentAuto.source == ChainageSource.KMZ || currentAuto.source == ChainageSource.CUSTOM_CORRECTION)
            }
            ?: resolvedFromGps?.originalKmzMetres

        if (resolvedOriginalKmzMetres == null) {
            val msg = "Waiting for valid GPS location on the KMZ/KML alignment."
            showToast(msg, ToastType.WARNING)
            onResult?.invoke(false, msg)
            return
        }

        val resolvedPos = KmzCalibrationEngine.resolveAlignmentPositionForOriginalChainage(
            routeData = effectiveRoute,
            originalKmzMetres = resolvedOriginalKmzMetres,
            targetAlignment = targetAlignment
        )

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

        // Duplicate-reference prevention: reject identical reference at same anchor
        if (KmzCalibrationEngine.isDuplicateCalibration(
                calibrations = _kmzCalibrationsMap.value,
                routeId = effectiveRoute.id,
                alignmentId = resolvedAlignId,
                originalKmzMetres = resolvedOriginalKmzMetres,
                manualReferenceMetres = parsedManualRef.metres
            )
        ) {
            val dupMsg = "Duplicate calibration reference (${parsedManualRef.format()} at ${Chainage(resolvedOriginalKmzMetres).format()}) already exists."
            showToast(dupMsg, ToastType.WARNING)
            onResult?.invoke(false, dupMsg)
            return
        }

        // Check if an existing calibration on this route & alignment is at the same anchor position (within 25 m);
        // if so, update it in-place while preserving its previous reference details in editHistory.
        val existingAtSameAnchor = _kmzCalibrationsMap.value.entries.firstOrNull { (_, existing) ->
            val exAlign = existing.alignmentId.ifBlank { existing.routeId }
            existing.routeId == effectiveRoute.id &&
                exAlign == resolvedAlignId &&
                kotlin.math.abs(existing.originalKmzMetres - resolvedOriginalKmzMetres) <=
                KmzCalibrationEngine.SAME_ANCHOR_MERGE_PROXIMITY_METRES
        }

        val activeProjectId = activeManagedProject.value?.id.orEmpty()
        val hadNoSavedCalibrationsForRoute = _kmzCalibrationsMap.value.values.none { it.routeId == effectiveRoute.id }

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
                projectId = activeProjectId
            ).copy(isPrimary = true)
        } else {
            KmzCalibrationEngine.createCalibration(
                routeData = effectiveRoute,
                alignment = targetAlignment,
                originalKmzMetres = resolvedOriginalKmzMetres,
                manualReferenceMetres = parsedManualRef.metres,
                anchorDistanceAlongMetres = resolvedPos.distanceAlongAlignmentMetres,
                anchorPoint = effectiveGpsPt ?: resolvedPos.point,
                gpsAccuracyMetres = effectiveGpsAccuracy,
                signedLateralOffsetMetres = effectiveSignedLateral,
                centerlineOffsetZone = effectiveOffsetZone,
                isPrimary = true,
                projectId = activeProjectId,
                alignmentDirection = targetAlignment?.direction.orEmpty(),
                isValidated = true
            )
        }

        val recordKey = KmzCalibrationEngine.recordStorageKey(calibration)
        val updatedMap = _kmzCalibrationsMap.value.toMutableMap().apply {
            existingAtSameAnchor?.key?.let { remove(it) }
            remove(KmzCalibrationEngine.storageKey(calibration.routeId, calibration.alignmentId))
            // Only replace conflict resolution flag on same local stretch (<= 500 m);
            // preserve all adjacent/extended and disjoint calibration zones intact.
            entries.forEach { (k, existing) ->
                val exAlign = existing.alignmentId.ifBlank { existing.routeId }
                val sameLocalStretch = kotlin.math.abs(existing.anchorDistanceAlongMetres - calibration.anchorDistanceAlongMetres) <=
                    KmzCalibrationEngine.SAME_STRETCH_CONFLICT_PROXIMITY_METRES
                if (existing.routeId == calibration.routeId &&
                    exAlign == resolvedAlignId &&
                    sameLocalStretch &&
                    existing.isPrimary
                ) {
                    put(k, existing.copy(isPrimary = false))
                }
            }
            put(recordKey, calibration)
        }.toMap()

        _primaryKmzCalibrationId.value = calibration.id
        // Automatically activate calibration whenever a valid calibration is applied
        _isPrimaryKmzCalibrationActive.value = true

        _kmzCalibrationsMap.value = updatedMap
        syncActiveProjectCalibrations(
            calibrations = updatedMap,
            primaryActive = _isPrimaryKmzCalibrationActive.value,
            primaryId = _primaryKmzCalibrationId.value,
            updatePrimaryId = true
        )

        preferencesManager.launchSafeEdit {
            preferencesManager.saveAllKmzCalibrations(updatedMap)
            preferencesManager.updatePrimaryKmzCalibrationActive(_isPrimaryKmzCalibrationActive.value)
            preferencesManager.updatePrimaryKmzCalibrationId(_primaryKmzCalibrationId.value)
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

        val refreshedMatch = computeAutoMatchForState(
            loc = locForEval,
            route = effectiveRoute,
            calibrations = updatedMap
        )
        _autoMatchStateFlow.value = refreshedMatch
        syncKmzCalibrationDerivedState(effectiveRoute, updatedMap, refreshedMatch)
        CtecsNavigationTelemetryHub.updateTelemetry(matchResult = liveMatchResult.value)
        com.example.widget.CtecsWidgetUpdater.updateAllWidgets(getApplication())

        val stateTag = if (_isPrimaryKmzCalibrationActive.value) "" else " (Saved — Calibration Inactive)"
        val msg = "Calibrated ${calibration.manualReferenceChainage.format()} (${calibration.formattedOffset} within ±2 km)$stateTag"
        showToast(msg, ToastType.SUCCESS)
        onResult?.invoke(true, msg)
    }

    /**
     * Manually activates or deactivates the primary Chainage Correction Calibration for the active project.
     * Preserves all saved calibration reference points, offsets, validation results, and edit history.
     * Reactivating restores the saved primary calibration immediately without recalibration.
     */
    fun setPrimaryKmzCalibrationActive(active: Boolean, showFeedback: Boolean = true) {
        if (_isPrimaryKmzCalibrationActive.value == active) {
            syncKmzCalibrationDerivedState()
            return
        }
        _isPrimaryKmzCalibrationActive.value = active
        syncActiveProjectCalibrations(
            calibrations = _kmzCalibrationsMap.value,
            primaryActive = active
        )
        preferencesManager.launchSafeEdit {
            preferencesManager.updatePrimaryKmzCalibrationActive(active)
        }

        progressionTracker.resetAutoChainageFilterOnly()
        ChainageMatcher.resetJumpValidationState()
        lastCalculatedMatchResult = null

        val baseRoute = activeRouteData.value
        val effectiveRoute = baseRoute?.let { r ->
            selectedAlignmentId.value?.takeIf { it.isNotBlank() }?.let { r.copy(selectedAlignmentId = it) } ?: r
        }
        val refreshedMatch = computeAutoMatchForState(
            loc = locationTracker.locationState.value,
            route = effectiveRoute,
            calibrations = _kmzCalibrationsMap.value
        )
        _autoMatchStateFlow.value = refreshedMatch
        syncKmzCalibrationDerivedState(effectiveRoute, _kmzCalibrationsMap.value, refreshedMatch)
        CtecsNavigationTelemetryHub.updateTelemetry(matchResult = liveMatchResult.value)
        com.example.widget.CtecsWidgetUpdater.updateAllWidgets(getApplication())

        if (showFeedback) {
            val statusMsg = if (active) {
                "Chainage Calibration Active"
            } else {
                "Chainage Calibration Inactive — using original KMZ/KML"
            }
            showToast(statusMsg, if (active) ToastType.SUCCESS else ToastType.INFO)
        }
    }

    /**
     * One-tap toggle used by the Home Page Chainage Card bottom-right switch.
     * Reflects actual saved calibration state and never fakes an active state when no calibration exists.
     */
    fun togglePrimaryKmzCalibrationActive() {
        val hasSaved = _kmzCalibrationsMap.value.isNotEmpty() || _activeKmzCalibration.value != null
        if (!hasSaved) {
            showToast("No saved calibration reference yet", ToastType.INFO)
            return
        }
        setPrimaryKmzCalibrationActive(!_isPrimaryKmzCalibrationActive.value, showFeedback = true)
    }

    /**
     * Explicitly designates a saved calibration reference as the authoritative Primary calibration
     * for its alignment & coverage zone (yielding any overlapping primary while preserving disjoint zones),
     * and resolves any active overlap conflict cleanly.
     */
    fun setPrimaryKmzCalibration(calibrationId: String) {
        val currentMap = _kmzCalibrationsMap.value
        val target = currentMap.values.firstOrNull { it.id == calibrationId } ?: return
        val targetAlign = target.alignmentId.ifBlank { target.routeId }
        val updatedMap = currentMap.mapValues { (_, cal) ->
            val calAlign = cal.alignmentId.ifBlank { cal.routeId }
            val sameAlign = cal.routeId == target.routeId && calAlign == targetAlign
            val overlapsTarget = kotlin.math.abs(cal.anchorDistanceAlongMetres - target.anchorDistanceAlongMetres) <=
                (cal.coverageRadiusMetres + target.coverageRadiusMetres)
            when {
                cal.id == target.id -> cal.copy(isPrimary = true)
                sameAlign && overlapsTarget && cal.isPrimary -> cal.copy(isPrimary = false)
                else -> cal
            }
        }
        _primaryKmzCalibrationId.value = target.id
        _isPrimaryKmzCalibrationActive.value = true
        _kmzCalibrationsMap.value = updatedMap
        syncActiveProjectCalibrations(
            calibrations = updatedMap,
            primaryActive = true,
            primaryId = target.id,
            updatePrimaryId = true
        )
        preferencesManager.launchSafeEdit {
            preferencesManager.saveAllKmzCalibrations(updatedMap)
            preferencesManager.updatePrimaryKmzCalibrationActive(true)
            preferencesManager.updatePrimaryKmzCalibrationId(target.id)
        }

        progressionTracker.resetAutoChainageFilterOnly()
        ChainageMatcher.resetJumpValidationState()
        lastCalculatedMatchResult = null

        val baseRoute = activeRouteData.value
        val effectiveRoute = baseRoute?.let { r ->
            selectedAlignmentId.value?.takeIf { it.isNotBlank() }?.let { r.copy(selectedAlignmentId = it) } ?: r
        }
        val refreshedMatch = computeAutoMatchForState(
            loc = locationTracker.locationState.value,
            route = effectiveRoute,
            calibrations = updatedMap
        )
        _autoMatchStateFlow.value = refreshedMatch
        syncKmzCalibrationDerivedState(effectiveRoute, updatedMap, refreshedMatch)
        CtecsNavigationTelemetryHub.updateTelemetry(matchResult = liveMatchResult.value)
        com.example.widget.CtecsWidgetUpdater.updateAllWidgets(getApplication())
        showToast("Calibration set to ${target.manualReferenceChainage.format()}", ToastType.SUCCESS)
    }

    fun resolveConflictingKmzCalibration(keepCalibrationId: String) {
        setPrimaryKmzCalibration(keepCalibrationId)
    }

    /**
     * Updates the primary calibration Active/Inactive flag for any specific Project ID.
     * If [projectId] is the active project, immediately synchronizes the centralized calibration engine.
     */
    fun setProjectPrimaryCalibrationActive(projectId: String, active: Boolean) {
        if (activeManagedProject.value?.id == projectId) {
            setPrimaryKmzCalibrationActive(active, showFeedback = true)
        } else {
            centralizedProjectRepository.updateCalibrationState(
                projectId = projectId,
                primaryCalibrationActive = active
            )
        }
    }

    /**
     * Edits an existing calibration reference in the Smart Calibration Chainage List:
     * - Updates manual reference chainage and/or GPS reference position (or original KMZ chainage).
     * - Recalculates correction offset automatically.
     * - Revalidates alignment matching, signed lateral offset, and GPS accuracy.
     * - Preserves previous reference details in calibration history.
     * - Updates dependent chainage calculations immediately.
     */
    fun editManualKmzCalibration(
        calibrationId: String,
        newManualReferenceInput: String,
        newOriginalKmzInput: String? = null,
        newGpsPointOverride: GeoPoint? = null,
        newGpsAccuracyOverride: Float? = null,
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

        val (parsedManualRef, parseErr) = KmzCalibrationEngine.parseManualReferenceChainage(newManualReferenceInput)
        if (parsedManualRef == null || parseErr != null) {
            val msg = parseErr ?: "Invalid manual reference chainage."
            showToast(msg, ToastType.ERROR)
            onResult?.invoke(false, msg)
            return
        }

        val parsedNewOriginal: Long? = if (!newOriginalKmzInput.isNullOrBlank()) {
            val (parsedOrig, origErr) = KmzCalibrationEngine.parseManualReferenceChainage(newOriginalKmzInput)
            if (parsedOrig == null || origErr != null) {
                val msg = origErr ?: "Invalid original KMZ/KML chainage."
                showToast(msg, ToastType.ERROR)
                onResult?.invoke(false, msg)
                return
            }
            parsedOrig.metres
        } else null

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
            projectId = activeManagedProject.value?.id
        ).copy(isPrimary = true)

        val editedAlign = edited.alignmentId.ifBlank { edited.routeId }
        val newKey = KmzCalibrationEngine.recordStorageKey(edited)
        val updatedMap = _kmzCalibrationsMap.value.toMutableMap().apply {
            remove(existingEntry.key)
            entries.forEach { (k, existing) ->
                val exAlign = existing.alignmentId.ifBlank { existing.routeId }
                val sameLocalStretch = kotlin.math.abs(existing.anchorDistanceAlongMetres - edited.anchorDistanceAlongMetres) <=
                    KmzCalibrationEngine.SAME_STRETCH_CONFLICT_PROXIMITY_METRES
                if (existing.routeId == edited.routeId &&
                    exAlign == editedAlign &&
                    sameLocalStretch &&
                    existing.isPrimary
                ) {
                    put(k, existing.copy(isPrimary = false))
                }
            }
            put(newKey, edited)
        }.toMap()
        _primaryKmzCalibrationId.value = edited.id
        _isPrimaryKmzCalibrationActive.value = true
        _kmzCalibrationsMap.value = updatedMap
        syncActiveProjectCalibrations(
            calibrations = updatedMap,
            primaryActive = true,
            primaryId = edited.id,
            updatePrimaryId = true
        )

        preferencesManager.launchSafeEdit {
            preferencesManager.saveAllKmzCalibrations(updatedMap)
            preferencesManager.updatePrimaryKmzCalibrationActive(true)
            preferencesManager.updatePrimaryKmzCalibrationId(edited.id)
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

        val refreshedMatch = computeAutoMatchForState(
            loc = locationTracker.locationState.value,
            route = effectiveRoute,
            calibrations = updatedMap
        )
        _autoMatchStateFlow.value = refreshedMatch
        syncKmzCalibrationDerivedState(effectiveRoute, updatedMap, refreshedMatch)
        CtecsNavigationTelemetryHub.updateTelemetry(matchResult = liveMatchResult.value)
        com.example.widget.CtecsWidgetUpdater.updateAllWidgets(getApplication())

        val msg = "Updated reference ${edited.manualReferenceChainage.format()} (${edited.formattedOffset})"
        showToast(msg, ToastType.SUCCESS)
        onResult?.invoke(true, msg)
    }

    /**
     * Deletes ONLY the selected calibration reference record from the Smart Calibration Chainage List:
     * - Stops applying its correction immediately if it was active.
     * - Restores original KMZ/KML chainage where no other valid calibration applies.
     * - Never deletes original KMZ/KML files or road geometry.
     */
    fun deleteManualKmzCalibration(
        calibrationId: String,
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

        val updatedMap = currentMap.toMap()
        if (_primaryKmzCalibrationId.value == deletedRef.id || deletedRef.isPrimary) {
            val replacementPrimary = updatedMap.values
                .filter { it.routeId == deletedRef.routeId && it.isEnabled }
                .maxByOrNull { it.updatedAtMs }
            _primaryKmzCalibrationId.value = replacementPrimary?.id
        }
        _kmzCalibrationsMap.value = updatedMap
        syncActiveProjectCalibrations(
            calibrations = updatedMap,
            primaryId = _primaryKmzCalibrationId.value,
            updatePrimaryId = true
        )

        preferencesManager.launchSafeEdit {
            preferencesManager.removeKmzCalibrationById(calibrationId)
            preferencesManager.updatePrimaryKmzCalibrationId(_primaryKmzCalibrationId.value)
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

            val refreshedMatch = computeAutoMatchForState(
                loc = locationTracker.locationState.value,
                route = effectiveRoute,
                calibrations = updatedMap
            )
            _autoMatchStateFlow.value = refreshedMatch
            syncKmzCalibrationDerivedState(effectiveRoute, updatedMap, refreshedMatch)
            CtecsNavigationTelemetryHub.updateTelemetry(matchResult = liveMatchResult.value)
            com.example.widget.CtecsWidgetUpdater.updateAllWidgets(getApplication())
        } else {
            syncKmzCalibrationDerivedState(null, updatedMap)
            CtecsNavigationTelemetryHub.updateTelemetry(matchResult = liveMatchResult.value)
            com.example.widget.CtecsWidgetUpdater.updateAllWidgets(getApplication())
        }

        val msg = "Deleted calibration reference ${deletedRef.manualReferenceChainage.format()}"
        showToast(msg, ToastType.INFO)
        onResult?.invoke(true, msg)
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
        if (_primaryKmzCalibrationId.value != null &&
            updatedMap.values.none { it.id == _primaryKmzCalibrationId.value }
        ) {
            _primaryKmzCalibrationId.value = updatedMap.values
                .firstOrNull { it.routeId == baseRoute.id && it.isPrimary }?.id
                ?: updatedMap.values.filter { it.routeId == baseRoute.id }.maxByOrNull { it.updatedAtMs }?.id
        }
        _kmzCalibrationsMap.value = updatedMap
        syncActiveProjectCalibrations(
            calibrations = updatedMap,
            primaryId = _primaryKmzCalibrationId.value,
            updatePrimaryId = true
        )

        preferencesManager.launchSafeEdit {
            preferencesManager.removeKmzCalibration(baseRoute.id, alignmentIdOverride)
            preferencesManager.updatePrimaryKmzCalibrationId(_primaryKmzCalibrationId.value)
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

        val refreshedMatch = computeAutoMatchForState(
            loc = locationTracker.locationState.value,
            route = effectiveRoute,
            calibrations = updatedMap
        )
        _autoMatchStateFlow.value = refreshedMatch
        syncKmzCalibrationDerivedState(effectiveRoute, updatedMap, refreshedMatch)
        CtecsNavigationTelemetryHub.updateTelemetry(matchResult = liveMatchResult.value)
        com.example.widget.CtecsWidgetUpdater.updateAllWidgets(getApplication())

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
        val (profileVersion, updatedProfile) = synchronized(projectProfileMutationLock) {
            projectProfileWriteVersion += 1L
            val next = _projectProfile.value.copy(roadSide = side)
            _projectProfile.value = next
            projectProfileWriteVersion to next
        }
        settingsAutoSaveCoordinator.updateCommittedSignature("project_profile", updatedProfile.hashCode())
        syncActiveManagedProjectOnRuntimeEdit(profile = updatedProfile, directionPrefs = updatedPrefs)

        // Synchronously publish authoritative locked manual direction state so Camera preview,
        // immediate photo/video captures, Home, Screensaver, Survey, and Notifications stay 100% consistent.
        val loc = locationTracker.locationState.value
        val currentMatch = _autoMatchStateFlow.value
        val route = activeRouteData.value
        val dirState = evaluateAndPublishSmartDirection(loc, currentMatch, route)
        _autoMatchStateFlow.value = currentMatch.copy(
            detectedSide = dirState.confirmedSide ?: normalizedLabel,
            smartDirectionState = dirState
        )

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
                val dirSnapshot = synchronized(smartDirectionMutationLock) { _smartDirectionPreferences.value }
                val profileSnapshot = synchronized(projectProfileMutationLock) { _projectProfile.value }
                preferencesManager.updateSmartDirectionPreferences(dirSnapshot)
                preferencesManager.updateProjectProfile(profileSnapshot)
            } finally {
                synchronized(smartDirectionMutationLock) {
                    if (writeVersion > smartDirectionFlushedVersion) {
                        smartDirectionFlushedVersion = writeVersion
                    }
                }
                synchronized(projectProfileMutationLock) {
                    if (profileVersion > projectProfileFlushedVersion) {
                        projectProfileFlushedVersion = profileVersion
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
        syncActiveManagedProjectOnRuntimeEdit(directionPrefs = updatedPrefs)

        // Synchronously hand control back to automatic GPS + KMZ/KML road-alignment detection
        val loc = locationTracker.locationState.value
        val currentMatch = _autoMatchStateFlow.value
        val route = activeRouteData.value
        val dirState = evaluateAndPublishSmartDirection(loc, currentMatch, route)
        _autoMatchStateFlow.value = currentMatch.copy(
            detectedSide = dirState.confirmedSide ?: "Unknown",
            smartDirectionState = dirState
        )

        preferencesManager.launchSafeEdit {
            try {
                val dirSnapshot = synchronized(smartDirectionMutationLock) { _smartDirectionPreferences.value }
                preferencesManager.updateSmartDirectionPreferences(dirSnapshot)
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
        val updatedPrefs = synchronized(smartDirectionMutationLock) {
            smartDirectionWriteVersion += 1L
            val next = _smartDirectionPreferences.value.copy(alignmentConvention = convention)
            _smartDirectionPreferences.value = next
            next
        }
        CtecsNavigationTelemetryHub.updateTelemetry(directionPreferences = updatedPrefs)
        syncActiveManagedProjectOnRuntimeEdit(directionPrefs = updatedPrefs)
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "alignment_direction_convention",
            sectionKey = "chainage",
            valueSignature = updatedPrefs.hashCode()
        ) {
            preferencesManager.executeSafeEdit {
                val (targetVersion, dirSnapshot) = synchronized(smartDirectionMutationLock) {
                    if (smartDirectionWriteVersion <= smartDirectionFlushedVersion) return@executeSafeEdit
                    smartDirectionWriteVersion to _smartDirectionPreferences.value
                }
                preferencesManager.updateSmartDirectionPreferences(dirSnapshot)
                synchronized(smartDirectionMutationLock) {
                    if (targetVersion > smartDirectionFlushedVersion) {
                        smartDirectionFlushedVersion = targetVersion
                    }
                }
            }
        }
    }

    private fun updateProjectProfileField(
        debounceMs: Long = 0L,
        syncProfileIdentityFields: Boolean = false,
        syncWorkTypeField: Boolean = false,
        syncHighwayRepo: Boolean = false,
        transform: (ProjectProfile) -> ProjectProfile
    ): ProjectProfile {
        val snapshot = synchronized(projectProfileMutationLock) {
            projectProfileWriteVersion += 1L
            val updated = transform(_projectProfile.value)
            _projectProfile.value = updated
            updated
        }
        syncActiveManagedProjectOnRuntimeEdit(
            profile = snapshot,
            syncProfileIdentityFields = syncProfileIdentityFields,
            syncWorkTypeField = syncWorkTypeField
        )
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "project_profile",
            sectionKey = "project",
            valueSignature = snapshot.hashCode(),
            debounceMs = debounceMs
        ) {
            preferencesManager.executeSafeEdit {
                val (targetVersion, targetSnapshot) = synchronized(projectProfileMutationLock) {
                    if (projectProfileWriteVersion <= projectProfileFlushedVersion) return@executeSafeEdit
                    projectProfileWriteVersion to _projectProfile.value
                }
                preferencesManager.updateProjectProfile(targetSnapshot)
                if (syncHighwayRepo) {
                    syncProjectToRepository(targetSnapshot)
                }
                synchronized(projectProfileMutationLock) {
                    if (targetVersion > projectProfileFlushedVersion) {
                        projectProfileFlushedVersion = targetVersion
                    }
                }
            }
        }
        return snapshot
    }

    fun updateLane(lane: String) {
        val clean = lane.trim()
        updateProjectProfileField { it.copy(lane = clean) }
    }

    fun updateActivity(activity: String) {
        val clean = activity.trim()
        updateProjectProfileField { it.copy(activity = clean) }
    }

    fun updateSubActivity(subActivity: String) {
        val clean = subActivity.trim()
        updateProjectProfileField { it.copy(subActivity = clean) }
    }

    fun updateCustomDescription(description: String) {
        val clean = description.trim()
        updateProjectProfileField(
            debounceMs = com.example.settings.SettingsAutoSaveCoordinator.CONTINUOUS_INPUT_DEBOUNCE_MS
        ) { it.copy(customDescription = clean) }
    }

    fun updateWorkType(workType: String) {
        val clean = workType.trim()
        updateProjectProfileField(syncWorkTypeField = true) { it.copy(workType = clean) }
    }

    fun saveProjectProfile(profile: ProjectProfile) {
        updateProjectProfileField(
            syncProfileIdentityFields = true,
            syncHighwayRepo = true
        ) { profile }
        viewModelScope.launch {
            _uiMessages.emit(UiMessage.Success("Project profile saved"))
        }
    }

    fun saveProjectProfileSilent(profile: ProjectProfile) {
        updateProjectProfileField(
            debounceMs = com.example.settings.SettingsAutoSaveCoordinator.CONTINUOUS_INPUT_DEBOUNCE_MS,
            syncProfileIdentityFields = true,
            syncHighwayRepo = true
        ) { profile }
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

    private fun updateOverlayConfigViaCoordinator(config: OverlayConfig) {
        synchronized(overlayConfigMutationLock) {
            overlayConfigWriteVersion += 1L
            _overlayConfig.value = config
        }
        syncActiveManagedProjectOnRuntimeEdit(overlay = config)
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "overlay_config",
            sectionKey = "timestamp",
            valueSignature = config.hashCode()
        ) {
            preferencesManager.executeSafeEdit {
                val (targetVersion, targetSnapshot) = synchronized(overlayConfigMutationLock) {
                    if (overlayConfigWriteVersion <= overlayConfigFlushedVersion) return@executeSafeEdit
                    overlayConfigWriteVersion to _overlayConfig.value
                }
                preferencesManager.updateOverlayConfig(targetSnapshot)
                synchronized(overlayConfigMutationLock) {
                    if (targetVersion > overlayConfigFlushedVersion) {
                        overlayConfigFlushedVersion = targetVersion
                    }
                }
            }
        }
    }

    fun saveOverlayConfig(config: OverlayConfig) {
        updateOverlayConfigViaCoordinator(config)
        viewModelScope.launch {
            _uiMessages.emit(UiMessage.Success("Overlay configuration saved"))
        }
    }

    fun saveOverlayConfigSilent(config: OverlayConfig) {
        updateOverlayConfigViaCoordinator(config)
    }

    fun resetMiniMapDefaults() {
        val (writeVersion, updated) = synchronized(overlayConfigMutationLock) {
            overlayConfigWriteVersion += 1L
            val next = _overlayConfig.value.copy(
                showMapInset = true,
                photoMiniMap = com.example.model.MiniMapStyleConfig(),
                videoMiniMap = com.example.model.MiniMapStyleConfig()
            )
            _overlayConfig.value = next
            overlayConfigWriteVersion to next
        }
        settingsAutoSaveCoordinator.updateCommittedSignature("overlay_config", updated.hashCode())
        preferencesManager.launchSafeEdit {
            try {
                val snapshot = synchronized(overlayConfigMutationLock) { _overlayConfig.value }
                preferencesManager.updateOverlayConfig(snapshot)
                preferencesManager.updateMiniMapViewDistance(
                    com.example.ui.map.MiniMapViewDistancePreference()
                )
            } finally {
                synchronized(overlayConfigMutationLock) {
                    if (writeVersion > overlayConfigFlushedVersion) {
                        overlayConfigFlushedVersion = writeVersion
                    }
                }
            }
        }
        recenterHomeMiniMap()
        viewModelScope.launch {
            _uiMessages.emit(UiMessage.Info("Mini Map settings reset to default"))
        }
    }

    private fun updateCameraSettingsViaCoordinator(settings: com.example.model.CameraSettings) {
        synchronized(cameraSettingsMutationLock) {
            cameraSettingsWriteVersion += 1L
            _cameraSettings.value = settings
        }
        syncActiveManagedProjectOnRuntimeEdit(camera = settings)
        settingsAutoSaveCoordinator.saveSetting(
            settingKey = "camera_settings",
            sectionKey = "camera",
            valueSignature = settings.hashCode()
        ) {
            preferencesManager.executeSafeEdit {
                val (targetVersion, targetSnapshot) = synchronized(cameraSettingsMutationLock) {
                    if (cameraSettingsWriteVersion <= cameraSettingsFlushedVersion) return@executeSafeEdit
                    cameraSettingsWriteVersion to _cameraSettings.value
                }
                preferencesManager.updateCameraSettings(targetSnapshot)
                synchronized(cameraSettingsMutationLock) {
                    if (targetVersion > cameraSettingsFlushedVersion) {
                        cameraSettingsFlushedVersion = targetVersion
                    }
                }
            }
        }
    }

    private fun mutateCameraSettingsImmediately(
        syncProject: Boolean = false,
        transform: (com.example.model.CameraSettings) -> com.example.model.CameraSettings
    ): com.example.model.CameraSettings {
        val (writeVersion, updated) = synchronized(cameraSettingsMutationLock) {
            cameraSettingsWriteVersion += 1L
            val next = transform(_cameraSettings.value)
            _cameraSettings.value = next
            cameraSettingsWriteVersion to next
        }
        settingsAutoSaveCoordinator.updateCommittedSignature("camera_settings", updated.hashCode())
        if (syncProject) {
            syncActiveManagedProjectOnRuntimeEdit(camera = updated)
        }
        preferencesManager.launchSafeEdit {
            try {
                val snapshot = synchronized(cameraSettingsMutationLock) { _cameraSettings.value }
                preferencesManager.updateCameraSettings(snapshot)
            } finally {
                synchronized(cameraSettingsMutationLock) {
                    if (writeVersion > cameraSettingsFlushedVersion) {
                        cameraSettingsFlushedVersion = writeVersion
                    }
                }
            }
        }
        return updated
    }

    fun saveCameraSettings(settings: com.example.model.CameraSettings) {
        updateCameraSettingsViaCoordinator(settings)
        viewModelScope.launch {
            _uiMessages.emit(UiMessage.Success("Camera settings saved"))
        }
    }

    fun saveCameraSettingsSilent(settings: com.example.model.CameraSettings) {
        updateCameraSettingsViaCoordinator(settings)
    }

    fun toggleRecordAudio() {
        val updated = mutateCameraSettingsImmediately { current ->
            current.copy(recordAudio = !current.recordAudio)
        }
        val state = if (updated.recordAudio) "enabled" else "disabled"
        showToast("Audio recording $state", ToastType.SETTINGS_SAVED)
    }

    fun setCaptureMode(mode: com.example.model.CaptureMode) {
        _captureMode.value = mode
        preferencesManager.launchSafeEdit {
            preferencesManager.updateCaptureMode(mode)
        }
    }

    fun setCameraMode(mode: CameraMode) {
        val (camVersion, nextCam) = synchronized(cameraSettingsMutationLock) {
            cameraSettingsWriteVersion += 1L
            val next = _cameraSettings.value.copy(cameraMode = mode)
            _cameraSettings.value = next
            cameraSettingsWriteVersion to next
        }
        val (overlayVersion, nextOverlay) = synchronized(overlayConfigMutationLock) {
            overlayConfigWriteVersion += 1L
            val current = _overlayConfig.value
            val next = when (mode) {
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
            _overlayConfig.value = next
            overlayConfigWriteVersion to next
        }
        settingsAutoSaveCoordinator.updateCommittedSignature("camera_settings", nextCam.hashCode())
        settingsAutoSaveCoordinator.updateCommittedSignature("overlay_config", nextOverlay.hashCode())
        syncActiveManagedProjectOnRuntimeEdit(overlay = nextOverlay, camera = nextCam)
        preferencesManager.launchSafeEdit {
            try {
                val camSnapshot = synchronized(cameraSettingsMutationLock) { _cameraSettings.value }
                val overlaySnapshot = synchronized(overlayConfigMutationLock) { _overlayConfig.value }
                preferencesManager.updateCameraSettings(camSnapshot)
                preferencesManager.updateOverlayConfig(overlaySnapshot)
            } finally {
                synchronized(cameraSettingsMutationLock) {
                    if (camVersion > cameraSettingsFlushedVersion) {
                        cameraSettingsFlushedVersion = camVersion
                    }
                }
                synchronized(overlayConfigMutationLock) {
                    if (overlayVersion > overlayConfigFlushedVersion) {
                        overlayConfigFlushedVersion = overlayVersion
                    }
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
        mutateCameraSettingsImmediately { current ->
            current.copy(exposureCompensationStep = clamped)
        }
    }

    fun setCameraAutoBrightness(enabled: Boolean) {
        if (enabled) {
            _exposureCompensation.value = 0
            _captureExposureNormalized.value = CameraBrightnessEngine.NEUTRAL_EXPOSURE_LEVEL
            _captureExposureEvStops.value = 0f
        }
        mutateCameraSettingsImmediately { current ->
            current.copy(
                autoBrightnessEnabled = enabled,
                exposureCompensationStep = if (enabled) 0 else current.exposureCompensationStep
            )
        }
    }

    fun setCameraManualBrightness(normalizedLevel: Float) {
        val clamped = CameraBrightnessEngine.clampNormalizedExposure(normalizedLevel)
        _captureExposureNormalized.value = clamped
        mutateCameraSettingsImmediately { current ->
            current.copy(
                autoBrightnessEnabled = false,
                manualPreviewBrightness = clamped
            )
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
        val updated = mutateCameraSettingsImmediately { current ->
            val next = when (current.captureTimer) {
                com.example.model.CaptureTimer.OFF -> com.example.model.CaptureTimer.SEC_3
                com.example.model.CaptureTimer.SEC_3 -> com.example.model.CaptureTimer.SEC_5
                com.example.model.CaptureTimer.SEC_5 -> com.example.model.CaptureTimer.SEC_10
                com.example.model.CaptureTimer.SEC_10 -> com.example.model.CaptureTimer.OFF
            }
            current.copy(captureTimer = next)
        }
        viewModelScope.launch {
            _uiMessages.emit(UiMessage.Info("Timer: ${updated.captureTimer.label}"))
        }
    }

    fun cycleGrid() {
        val updated = mutateCameraSettingsImmediately { current ->
            val next = when (current.gridMode) {
                com.example.model.CameraGridMode.OFF -> com.example.model.CameraGridMode.GRID_3X3
                com.example.model.CameraGridMode.GRID_3X3 -> com.example.model.CameraGridMode.GRID_4X4
                com.example.model.CameraGridMode.GRID_4X4 -> com.example.model.CameraGridMode.OFF
            }
            current.copy(gridMode = next)
        }
        viewModelScope.launch {
            _uiMessages.emit(UiMessage.Info("Grid: ${updated.gridMode.label}"))
        }
    }

    fun cycleCameraCropMode() {
        val updated = mutateCameraSettingsImmediately { current ->
            current.copy(cropMode = current.cropMode.next())
        }
        showToast("Frame: ${updated.cropMode.label}", ToastType.INFO)
    }

    fun setCameraCropMode(mode: com.example.model.CameraCropMode) {
        val updated = mutateCameraSettingsImmediately { current ->
            current.copy(cropMode = mode)
        }
        showToast("Frame: ${updated.cropMode.label}", ToastType.INFO)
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
                    roadSide = match.detectedSide,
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
                    detectedSide = latestDir.confirmedSide ?: current.detectedSide,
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
            videoQualityPreset = com.example.model.OutputQualityPreset.MAXIMUM,
            videoOutputSizeOptimization = false,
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
            var lastRecordedMs = nowMs
            cameraMatchResult.collect { match ->
                if (_isRecording.value && !_isRecordingPaused.value) {
                    val m = match.chainage?.metres
                    val t = System.currentTimeMillis()
                    if (m != lastRecordedChainage && (t - lastRecordedMs) >= 300L) {
                        lastRecordedChainage = m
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
        _isRecording.value = false
        _isRecordingPaused.value = false
        _recordingDurationSeconds.value = 0
        videoTickerJob?.cancel()
        videoChainageCollectorJob?.cancel()
        CtecsNavigationTelemetryHub.sharedDirectionManager.onVideoRecordingStateChanged(false)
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
            publishToMediaStore = true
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
                        withContext(Dispatchers.Main) {
                            showToast("Video saved (${finalState.method.displayLabel}, $secText)", ToastType.SUCCESS)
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
        settingsAutoSaveCoordinator.clearAllPendingAndSignatures()
        val resetProfile = ProjectProfile()
        val resetOverlay = OverlayConfig()
        val resetCamera = com.example.model.CameraSettings()
        val resetDirPrefs = com.example.model.SmartDirectionPreferences()
        val resetScreensaver = HomeScreensaverSettings()
        val resetNavNotif = com.example.model.NavigationNotificationSettings()
        val resetWidget = com.example.model.CtecsWidgetSettings()
        val resetKmAlerts = com.example.model.KmStoneAlertSettings()

        synchronized(themeModeMutationLock) {
            themeModeWriteVersion += 1L
            _themeMode.value = "system"
            themeModeFlushedVersion = themeModeWriteVersion
        }
        synchronized(projectProfileMutationLock) {
            projectProfileWriteVersion += 1L
            _projectProfile.value = resetProfile
            projectProfileFlushedVersion = projectProfileWriteVersion
        }
        synchronized(overlayConfigMutationLock) {
            overlayConfigWriteVersion += 1L
            _overlayConfig.value = resetOverlay
            overlayConfigFlushedVersion = overlayConfigWriteVersion
        }
        synchronized(cameraSettingsMutationLock) {
            cameraSettingsWriteVersion += 1L
            _cameraSettings.value = resetCamera
            cameraSettingsFlushedVersion = cameraSettingsWriteVersion
        }
        synchronized(smartDirectionMutationLock) {
            smartDirectionWriteVersion += 1L
            _smartDirectionPreferences.value = resetDirPrefs
            smartDirectionFlushedVersion = smartDirectionWriteVersion
        }
        synchronized(homeScreensaverMutationLock) {
            homeScreensaverWriteVersion += 1L
            _homeScreensaverSettings.value = resetScreensaver
            homeScreensaverFlushedVersion = homeScreensaverWriteVersion
        }
        synchronized(navNotifMutationLock) {
            navNotifWriteVersion += 1L
            _navigationNotificationSettings.value = resetNavNotif
            navNotifFlushedVersion = navNotifWriteVersion
        }
        synchronized(widgetSettingsMutationLock) {
            widgetSettingsWriteVersion += 1L
            _widgetSettings.value = resetWidget
            widgetSettingsFlushedVersion = widgetSettingsWriteVersion
        }
        synchronized(kmStoneAlertMutationLock) {
            kmStoneAlertWriteVersion += 1L
            _kmStoneAlertSettings.value = resetKmAlerts
            kmStoneAlertFlushedVersion = kmStoneAlertWriteVersion
        }

        _manualChainage.value = null
        _manualChainageText.value = null
        _liveManualCalibration.value = com.example.model.ManualChainageCalibrationState()
        _manualCalibrationCommand.value = com.example.model.ManualChainageCalibrationState()
        _kmzCalibrationsMap.value = emptyMap()
        lastPersistedManualMetres = null
        lastPersistedManualCalibrated = false
        progressionTracker.resetManualProgressionSession()
        selectedAlignmentId.value = null
        _isFlashOn.value = false
        _isFrontCamera.value = false
        _captureMode.value = com.example.model.CaptureMode.PHOTO
        _currentZoomRatio.value = 1.0f
        _exposureCompensation.value = 0
        progressionTracker.clearManualSide()

        activeManagedProject.value?.let { activeProj ->
            centralizedProjectRepository.updateProject(
                activeProj.copy(
                    selectedAlignmentId = null,
                    cameraConfig = com.example.model.ProjectCameraConfig(),
                    gpsDirectionConfig = com.example.model.ProjectGpsDirectionConfig()
                )
            )
        }

        settingsAutoSaveCoordinator.seedPersistedSignature("theme_mode", "system".hashCode())
        settingsAutoSaveCoordinator.seedPersistedSignature("project_profile", resetProfile.hashCode())
        settingsAutoSaveCoordinator.seedPersistedSignature("camera_settings", resetCamera.hashCode())
        settingsAutoSaveCoordinator.seedPersistedSignature("overlay_config", resetOverlay.hashCode())
        settingsAutoSaveCoordinator.seedPersistedSignature("screensaver_settings", resetScreensaver.hashCode())
        settingsAutoSaveCoordinator.seedPersistedSignature("navigation_notifications", resetNavNotif.hashCode())
        settingsAutoSaveCoordinator.seedPersistedSignature("widget_settings", resetWidget.hashCode())
        settingsAutoSaveCoordinator.seedPersistedSignature("km_stone_alerts", resetKmAlerts.hashCode())
        settingsAutoSaveCoordinator.seedPersistedSignature("offline_auto_preload", true.hashCode())
        settingsAutoSaveCoordinator.seedPersistedSignature("offline_wifi_only", false.hashCode())
        settingsAutoSaveCoordinator.seedPersistedSignature("map_theme", "system".hashCode())
        settingsAutoSaveCoordinator.seedPersistedSignature("map_type", "standard".hashCode())

        CtecsNavigationTelemetryHub.updateTelemetry(
            projectProfile = resetProfile,
            screensaverSettings = resetScreensaver,
            navigationNotificationSettings = resetNavNotif,
            widgetSettings = resetWidget,
            kmStoneAlertSettings = resetKmAlerts,
            directionPreferences = resetDirPrefs,
            is24HourFormat = false
        )
        com.example.widget.CtecsWidgetUpdater.cacheWidgetSettings(getApplication(), resetWidget)
        com.example.widget.CtecsWidgetUpdater.updateAllWidgets(getApplication())

        preferencesManager.launchSafeEdit {
            preferencesManager.resetAllSettings()
        }
        viewModelScope.launch {
            _uiMessages.emit(UiMessage.Info("All settings reset to defaults"))
        }
    }

    fun resetOverlayDefaults() {
        val reset = OverlayConfig()
        val writeVersion = synchronized(overlayConfigMutationLock) {
            overlayConfigWriteVersion += 1L
            _overlayConfig.value = reset
            overlayConfigWriteVersion
        }
        settingsAutoSaveCoordinator.updateCommittedSignature("overlay_config", reset.hashCode())
        syncActiveManagedProjectOnRuntimeEdit(overlay = reset)
        preferencesManager.launchSafeEdit {
            try {
                val snapshot = synchronized(overlayConfigMutationLock) { _overlayConfig.value }
                preferencesManager.updateOverlayConfig(snapshot)
            } finally {
                synchronized(overlayConfigMutationLock) {
                    if (writeVersion > overlayConfigFlushedVersion) {
                        overlayConfigFlushedVersion = writeVersion
                    }
                }
            }
        }
        viewModelScope.launch {
            _uiMessages.emit(UiMessage.Info("Reset to default overlay settings"))
        }
    }

    fun setCustomLogoImage(uri: Uri) {
        viewModelScope.launch {
            val savedPath = com.example.overlay.LogoProvider.saveCustomLogoToInternalStorage(getApplication(), uri)
            if (savedPath != null) {
                val (writeVersion, updated) = synchronized(overlayConfigMutationLock) {
                    overlayConfigWriteVersion += 1L
                    val next = _overlayConfig.value.copy(
                        showLogo = true,
                        logoPreset = "custom",
                        logoUri = savedPath
                    )
                    _overlayConfig.value = next
                    overlayConfigWriteVersion to next
                }
                settingsAutoSaveCoordinator.updateCommittedSignature("overlay_config", updated.hashCode())
                preferencesManager.executeSafeEdit {
                    try {
                        val snapshot = synchronized(overlayConfigMutationLock) { _overlayConfig.value }
                        preferencesManager.updateOverlayConfig(snapshot)
                    } finally {
                        synchronized(overlayConfigMutationLock) {
                            if (writeVersion > overlayConfigFlushedVersion) {
                                overlayConfigFlushedVersion = writeVersion
                            }
                        }
                    }
                }
                _uiMessages.emit(UiMessage.Success("Custom logo image saved successfully"))
            } else {
                _uiMessages.emit(UiMessage.Error("Failed to import custom logo image"))
            }
        }
    }

    fun removeCustomLogo() {
        val (writeVersion, updated) = synchronized(overlayConfigMutationLock) {
            overlayConfigWriteVersion += 1L
            val next = _overlayConfig.value.copy(
                logoPreset = "ctecs",
                logoUri = null
            )
            _overlayConfig.value = next
            overlayConfigWriteVersion to next
        }
        settingsAutoSaveCoordinator.updateCommittedSignature("overlay_config", updated.hashCode())
        preferencesManager.launchSafeEdit {
            try {
                val snapshot = synchronized(overlayConfigMutationLock) { _overlayConfig.value }
                preferencesManager.updateOverlayConfig(snapshot)
            } finally {
                synchronized(overlayConfigMutationLock) {
                    if (writeVersion > overlayConfigFlushedVersion) {
                        overlayConfigFlushedVersion = writeVersion
                    }
                }
            }
        }
        viewModelScope.launch {
            _uiMessages.emit(UiMessage.Info("Custom logo removed. Switched to CTECS preset."))
        }
    }

    private val _routeImportStatus = MutableStateFlow<String?>(null)
    val routeImportStatus: StateFlow<String?> = _routeImportStatus.asStateFlow()

    private val _routeImportError = MutableStateFlow<String?>(null)
    val routeImportError: StateFlow<String?> = _routeImportError.asStateFlow()

    fun clearRouteImportMessages() {
        _routeImportStatus.value = null
        _routeImportError.value = null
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
        viewModelScope.launch {
            _isImportingRoute.value = true
            _routeImportError.value = null
            _routeImportStatus.value = "Importing & parsing $displayName..."
            try {
                val result = routeRepository.importRouteFromUri(uri, displayName)
                if (result.isSuccess) {
                    val data = result.getOrNull()
                    if (data != null) {
                        activeManagedProject.value?.let { proj ->
                            centralizedProjectRepository.attachRouteToProject(proj.id, data.id, setAsPrimary = true)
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
                    val err = result.exceptionOrNull()?.message ?: "Import failed"
                    _routeImportStatus.value = null
                    _routeImportError.value = err
                    _uiMessages.emit(UiMessage.Error("Failed to import: $err"))
                    showToast("Import failed: $err", ToastType.ERROR)
                }
                onComplete?.invoke(result)
            } finally {
                _isImportingRoute.value = false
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
        viewModelScope.launch {
            selectedAlignmentId.value = null
            preferencesManager.updateSelectedAlignmentId(null)
            lastCalculatedMatchResult = null
            progressionTracker.resetChainageFilter()
            routeRepository.setActiveRoute(id)
            activeManagedProject.value?.let { proj ->
                centralizedProjectRepository.attachRouteToProject(proj.id, id, setAsPrimary = true)
            }
            _uiMessages.emit(UiMessage.Info("Active route updated"))
        }
    }

    fun deleteRoute(id: String) {
        viewModelScope.launch {
            selectedAlignmentId.value = null
            preferencesManager.updateSelectedAlignmentId(null)
            lastCalculatedMatchResult = null
            progressionTracker.resetChainageFilter()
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
                    isLandscape = isLandscapeShot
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
                    // Reset 10-minute manual direction inactivity timer ONLY on successful photograph capture
                    CtecsNavigationTelemetryHub.sharedDirectionManager.onPhotoCaptured()
                    _uiMessages.emit(UiMessage.Success("Photo saved: ${record?.fileName}"))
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
     * Triggers an immediate Home Chainage Card force refresh:
     * - Requests a fresh high-accuracy GPS fix and validates freshness/coordinates
     * - Validates the active KMZ/KML alignment and refreshes its spatial index without deleting files
     * - Resets only the automatic chainage smoothing buffer (strictly preserving manual LHS/RHS lock
     *   and any manual chainage calibration anchor)
     * - Retains the last reliable chainage if GPS is stale, weak, or off-route
     */
    fun triggerHomeChainageForceRefresh() {
        if (_chainageCardRefreshState.value == ChainageCardRefreshState.REFRESHING) return
        _chainageCardRefreshState.value = ChainageCardRefreshState.REFRESHING
        val previousReliable = lastCalculatedMatchResult ?: _autoMatchStateFlow.value.takeIf { it.chainage != null }

        homeChainageRefreshJob?.cancel()
        homeChainageRefreshJob = viewModelScope.launch(Dispatchers.Default) {
            try {
                locationTracker.refreshGpsAsync(forceNewFix = true, timeoutMs = 2_500L)
                val locState = locationTracker.locationState.value
                val gpsValidation = locationTracker.validateLocationState(locState)

                val routeOutcome = routeRepository.validateAndRefreshActiveRoute(forceRebuildCache = true)
                val selAlignId = selectedAlignmentId.value
                val effectiveRoute = routeOutcome.route?.let { route ->
                    if (selAlignId != null && route.alignments.any { it.id == selAlignId }) {
                        route.copy(selectedAlignmentId = selAlignId)
                    } else {
                        route
                    }
                }

                if (effectiveRoute == null || !routeOutcome.isValidGeometry) {
                    _chainageCardRefreshState.value = ChainageCardRefreshState.WARNING
                    showToast("No active KMZ/KML route loaded", ToastType.WARNING)
                } else if (!gpsValidation.isValid || !gpsValidation.isFresh || locState.point == null) {
                    if (previousReliable?.chainage != null) {
                        val retained = previousReliable.copy(
                            isUncertain = true,
                            lastReliableChainage = previousReliable.chainage
                        )
                        _autoMatchStateFlow.value = retained
                    }
                    _chainageCardRefreshState.value = ChainageCardRefreshState.WARNING
                    showToast("Awaiting fresh GPS (${gpsValidation.reason})", ToastType.WARNING)
                } else {
                    progressionTracker.resetAutoChainageFilterOnly()
                    ChainageMatcher.resetJumpValidationState()
                    stuckChainageMonitor.reset()
                    lastCalculatedMatchResult = null

                    val refreshedMatch = computeAutoMatchForState(
                        loc = locState,
                        route = effectiveRoute,
                        calibrations = _kmzCalibrationsMap.value
                    )
                    if (refreshedMatch.confidence != com.example.model.MatchConfidence.NO_MATCH &&
                        refreshedMatch.chainage != null
                    ) {
                        _autoMatchStateFlow.value = refreshedMatch
                        CtecsNavigationTelemetryHub.updateTelemetry(matchResult = liveMatchResult.value)
                        _chainageCardRefreshState.value = ChainageCardRefreshState.SUCCESS
                        showToast("Chainage recalibrated: ${liveMatchResult.value.displayChainage}", ToastType.SUCCESS)
                    } else {
                        if (previousReliable?.chainage != null) {
                            val retained = previousReliable.copy(
                                isUncertain = true,
                                lastReliableChainage = previousReliable.chainage
                            )
                            _autoMatchStateFlow.value = retained
                        }
                        _chainageCardRefreshState.value = ChainageCardRefreshState.WARNING
                        showToast("GPS off alignment — retained last reliable chainage", ToastType.WARNING)
                    }
                }
            } catch (e: Exception) {
                _chainageCardRefreshState.value = ChainageCardRefreshState.WARNING
                showToast("Chainage refresh interrupted", ToastType.WARNING)
            } finally {
                kotlinx.coroutines.delay(1_200L)
                _chainageCardRefreshState.value = ChainageCardRefreshState.IDLE
            }
        }
    }

    fun refreshLocation() {
        locationTracker.forceRefreshLocation()
        triggerHomeChainageForceRefresh()
    }

    // Injection for testing location
    fun simulateGps(lat: Double, lng: Double, accuracy: Float = 3.2f) {
        locationTracker.injectLocation(lat, lng, accuracy)
    }

    fun startLocation() {
        isAppForegrounded = true
        locationTracker.startTracking()
        if (!_isScreensaverScreenOff.value && !_isScreensaverAodActive.value) {
            compassTracker.startTracking()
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
                settings = _kmStoneAlertSettings.value,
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

    private fun applyProjectManagementStack(stack: List<ProjectManagementNavEntry>) {
        _projectManagementBackStack.value = stack
        when (val top = stack.lastOrNull()) {
            null, is ProjectManagementNavEntry.List -> {
                _isCreateProjectOpen.value = false
                _selectedProjectDashboardId.value = null
                _selectedProjectDashboardSection.value = null
            }
            is ProjectManagementNavEntry.Create -> {
                _isCreateProjectOpen.value = true
                _selectedProjectDashboardId.value = null
                _selectedProjectDashboardSection.value = null
            }
            is ProjectManagementNavEntry.Dashboard -> {
                _isCreateProjectOpen.value = false
                _selectedProjectDashboardId.value = top.projectId
                _selectedProjectDashboardSection.value = null
            }
            is ProjectManagementNavEntry.Section -> {
                _isCreateProjectOpen.value = false
                _selectedProjectDashboardId.value = top.projectId
                _selectedProjectDashboardSection.value = top.section
            }
        }
    }

    fun openProjectManagement(
        projectId: String? = null,
        section: com.example.model.ProjectDashboardSection? = null
    ) {
        val current = _currentTab.value
        if (current != AppTab.PROJECTS && current != AppTab.ROUTES) {
            _projectManagementOriginTab.value = current
        }
        val initialStack = when {
            projectId != null && section != null ->
                listOf(ProjectManagementNavEntry.Section(projectId, section))
            projectId != null ->
                listOf(ProjectManagementNavEntry.Dashboard(projectId))
            else ->
                listOf(ProjectManagementNavEntry.List)
        }
        applyProjectManagementStack(initialStack)
        _currentTab.value = AppTab.PROJECTS
        locationTracker.setHighFrequencyMode(false)
    }

    fun openCreateProject() {
        val base = _projectManagementBackStack.value.ifEmpty { listOf(ProjectManagementNavEntry.List) }
        if (base.lastOrNull() is ProjectManagementNavEntry.Create) return
        applyProjectManagementStack(base + ProjectManagementNavEntry.Create)
    }

    fun closeCreateProject() {
        val current = _projectManagementBackStack.value
        if (current.lastOrNull() is ProjectManagementNavEntry.Create) {
            val remaining = current.dropLast(1)
            if (remaining.isNotEmpty()) {
                applyProjectManagementStack(remaining)
            } else {
                applyProjectManagementStack(listOf(ProjectManagementNavEntry.List))
            }
        } else {
            _isCreateProjectOpen.value = false
        }
    }

    fun openProjectDashboard(
        projectId: String,
        section: com.example.model.ProjectDashboardSection? = null
    ) {
        val current = _projectManagementBackStack.value.ifEmpty { listOf(ProjectManagementNavEntry.List) }
        val next = mutableListOf<ProjectManagementNavEntry>()
        next.addAll(current)
        val dashEntry = ProjectManagementNavEntry.Dashboard(projectId)
        if (next.lastOrNull() != dashEntry) {
            next.add(dashEntry)
        }
        if (section != null) {
            val secEntry = ProjectManagementNavEntry.Section(projectId, section)
            if (next.lastOrNull() != secEntry) {
                next.add(secEntry)
            }
        }
        applyProjectManagementStack(next)
    }

    fun selectProjectDashboardSection(section: com.example.model.ProjectDashboardSection?) {
        val projectId = _selectedProjectDashboardId.value
        if (section == null) {
            val current = _projectManagementBackStack.value
            if (current.lastOrNull() is ProjectManagementNavEntry.Section) {
                navigateBackInProjectManagement()
            } else {
                _selectedProjectDashboardSection.value = null
            }
            return
        }
        if (projectId == null) {
            _selectedProjectDashboardSection.value = section
            return
        }
        val current = _projectManagementBackStack.value.ifEmpty {
            listOf(ProjectManagementNavEntry.Dashboard(projectId))
        }
        val targetEntry = ProjectManagementNavEntry.Section(projectId, section)
        if (current.lastOrNull() == targetEntry) return
        applyProjectManagementStack(current + targetEntry)
    }

    fun closeProjectDashboard() {
        val current = _projectManagementBackStack.value
        if (current.isEmpty()) {
            _selectedProjectDashboardSection.value = null
            _selectedProjectDashboardId.value = null
            return
        }
        val trimmed = current.dropLastWhile {
            it is ProjectManagementNavEntry.Section || it is ProjectManagementNavEntry.Dashboard
        }
        if (trimmed.isNotEmpty()) {
            applyProjectManagementStack(trimmed)
        } else {
            // Dashboard or Section was opened directly from another page (e.g. Camera -> Routes)
            navigateBackInProjectManagement()
        }
    }

    /**
     * Step-by-step Back navigation for Project Management and all its subpages.
     * Pops internal subpage history first (e.g., Calibration -> Highway Alignment ->
     * Project Dashboard -> Project List), and only exits Project Management to the
     * actual previous page ([projectManagementOriginTab]) once at the root entry.
     * Never forces navigation to Home unless Home was the actual previous page.
     */
    fun navigateBackInProjectManagement(): Boolean {
        val current = _projectManagementBackStack.value
        if (current.size > 1) {
            applyProjectManagementStack(current.dropLast(1))
            return true
        }
        val targetOrigin = _projectManagementOriginTab.value.takeIf {
            it != AppTab.PROJECTS && it != AppTab.ROUTES
        } ?: AppTab.HOME
        applyProjectManagementStack(emptyList())
        _currentTab.value = targetOrigin
        locationTracker.setHighFrequencyMode(targetOrigin == AppTab.CAMERA || targetOrigin == AppTab.SURVEY)
        return true
    }

    fun getRoutesForProject(
        project: com.example.model.ManagedProject,
        all: List<RouteEntity> = allRoutes.value
    ): List<RouteEntity> {
        val allowed = project.associatedRouteIds.toSet()
        return all.filter { it.id in allowed }
            .sortedWith(compareByDescending<RouteEntity> { it.id == project.primaryRouteId }.thenByDescending { it.importedAt })
    }

    private fun syncActiveProjectCalibrations(
        calibrations: Map<String, KmzManualCalibration>,
        primaryActive: Boolean? = null,
        primaryId: String? = null,
        updatePrimaryId: Boolean = false
    ) {
        val active = activeManagedProject.value ?: return
        centralizedProjectRepository.updateCalibrationState(
            projectId = active.id,
            calibrations = calibrations,
            primaryCalibrationActive = primaryActive,
            primaryCalibrationId = primaryId,
            updatePrimaryId = updatePrimaryId
        )
    }

    private fun syncActiveManagedProjectOnRuntimeEdit(
        profile: ProjectProfile = _projectProfile.value,
        overlay: OverlayConfig = _overlayConfig.value,
        camera: com.example.model.CameraSettings = _cameraSettings.value,
        directionPrefs: com.example.model.SmartDirectionPreferences = _smartDirectionPreferences.value,
        syncProfileIdentityFields: Boolean = false,
        syncWorkTypeField: Boolean = false
    ) {
        val current = activeManagedProject.value ?: return
        val base = when {
            syncProfileIdentityFields -> current.copy(
                name = profile.highwayId.ifBlank { current.name },
                location = profile.packageSection,
                startChainage = profile.startChainage,
                endChainage = profile.endChainage,
                workType = profile.workType,
                natureOfWork = profile.natureOfWork,
                laneConfiguration = profile.laneConfiguration,
                projectManager = profile.inspectorName
            )
            syncWorkTypeField -> current.copy(workType = profile.workType)
            else -> current
        }
        val nextCameraCfg = base.cameraConfig.copy(
            showProjectInfo = overlay.showProjectInfo,
            showChainage = overlay.showChainage,
            showTimestampProjectId = overlay.showTimestampProjectId,
            showTimestampWorkType = overlay.showTimestampWorkType,
            showTimestampStretchName = overlay.showTimestampStretchName,
            showTimestampNatureOfWork = overlay.showTimestampNatureOfWork,
            defaultRoadSide = profile.roadSide.label,
            defaultLane = profile.lane,
            defaultWorkType = if (syncProfileIdentityFields || syncWorkTypeField) {
                profile.workType
            } else {
                base.cameraConfig.defaultWorkType
            },
            defaultActivity = profile.activity,
            defaultSubActivity = profile.subActivity,
            customDescription = profile.customDescription,
            separator = profile.separator
        )
        val nextGpsCfg = base.gpsDirectionConfig.copy(
            gpsAccuracyThresholdMeters = camera.gpsAccuracyThresholdMeters,
            routeMatchingRadiusMeters = camera.routeMatchingRadiusMeters,
            directionControlMode = directionPrefs.controlMode,
            manualSide = directionPrefs.normalizedManualSide ?: base.gpsDirectionConfig.manualSide,
            alignmentDirectionConvention = directionPrefs.alignmentConvention
        )
        val updated = base.copy(
            cameraConfig = nextCameraCfg,
            gpsDirectionConfig = nextGpsCfg
        )
        if (updated != current) {
            centralizedProjectRepository.updateProject(updated)
        }
    }

    private fun captureLiveStateIntoActiveProject() {
        val current = activeManagedProject.value ?: return
        val liveDir = _smartDirectionPreferences.value
        val liveCam = _cameraSettings.value
        val liveOverlay = _overlayConfig.value
        val liveProfile = _projectProfile.value
        val updated = current.copy(
            selectedAlignmentId = selectedAlignmentId.value,
            calibrations = _kmzCalibrationsMap.value,
            primaryCalibrationActive = _isPrimaryKmzCalibrationActive.value,
            primaryCalibrationId = _primaryKmzCalibrationId.value,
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
        preferencesManager.runNonDestructiveVersionUpgradeIfNeeded()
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
            cameraSettings = _cameraSettings.value,
            overlayConfig = _overlayConfig.value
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
            val profileVersion = synchronized(projectProfileMutationLock) {
                projectProfileWriteVersion += 1L
                _projectProfile.value = cleanProfile
                projectProfileWriteVersion
            }
            settingsAutoSaveCoordinator.updateCommittedSignature("project_profile", cleanProfile.hashCode())
            preferencesManager.executeSafeEdit {
                try {
                    preferencesManager.updateProjectProfile(cleanProfile)
                    preferencesManager.updateDefinedProjects(emptyList())
                } finally {
                    synchronized(projectProfileMutationLock) {
                        if (profileVersion > projectProfileFlushedVersion) {
                            projectProfileFlushedVersion = profileVersion
                        }
                    }
                }
            }
        }
    }

    private suspend fun applyManagedProjectToRuntime(project: com.example.model.ManagedProject) {
        // 1. Project profile & legacy definedProjects mirror
        val nextProfile = project.toProjectProfile()
        val profileVersion = synchronized(projectProfileMutationLock) {
            projectProfileWriteVersion += 1L
            _projectProfile.value = nextProfile
            projectProfileWriteVersion
        }
        settingsAutoSaveCoordinator.updateCommittedSignature("project_profile", nextProfile.hashCode())
        preferencesManager.executeSafeEdit {
            try {
                preferencesManager.updateProjectProfile(nextProfile)
                preferencesManager.updateDefinedProjects(
                    centralizedProjectRepository.projects.value.map { it.toDefinedProject() }
                )
            } finally {
                synchronized(projectProfileMutationLock) {
                    if (profileVersion > projectProfileFlushedVersion) {
                        projectProfileFlushedVersion = profileVersion
                    }
                }
            }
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
        progressionTracker.resetChainageFilter()
        ChainageMatcher.resetJumpValidationState()

        if (!primaryId.isNullOrBlank()) {
            routeRepository.setActiveRoute(primaryId)
        } else {
            routeRepository.clearActiveRoute()
        }

        // 3. Project-isolated manual KMZ calibrations & primary Active/Inactive state (zero cross-project bleed!)
        val resolvedProjectPrimaryId = project.primaryCalibrationId
            ?.takeIf { id -> project.calibrations.values.any { it.id == id } }
            ?: project.calibrations.values.firstOrNull { it.isPrimary }?.id
            ?: project.calibrations.values.maxByOrNull { it.updatedAtMs }?.id
        _isPrimaryKmzCalibrationActive.value = project.primaryCalibrationActive
        _primaryKmzCalibrationId.value = resolvedProjectPrimaryId
        _kmzCalibrationsMap.value = project.calibrations
        preferencesManager.executeSafeEdit {
            preferencesManager.saveAllKmzCalibrations(project.calibrations)
            preferencesManager.updatePrimaryKmzCalibrationActive(project.primaryCalibrationActive)
            preferencesManager.updatePrimaryKmzCalibrationId(resolvedProjectPrimaryId)
        }

        // 4. Project-specific GPS & Direction configuration
        val gpsCfg = project.gpsDirectionConfig
        val (dirVersion, nextDirPrefs) = synchronized(smartDirectionMutationLock) {
            smartDirectionWriteVersion += 1L
            val next = _smartDirectionPreferences.value.copy(
                controlMode = gpsCfg.directionControlMode,
                manualOverrideSide = gpsCfg.manualSide,
                alignmentConvention = gpsCfg.alignmentDirectionConvention
            )
            _smartDirectionPreferences.value = next
            smartDirectionWriteVersion to next
        }
        val (overlayVersion, nextOverlayConfig) = synchronized(overlayConfigMutationLock) {
            overlayConfigWriteVersion += 1L
            val next = _overlayConfig.value.copy(
                showProjectInfo = project.cameraConfig.showProjectInfo,
                showChainage = project.cameraConfig.showChainage,
                showTimestampProjectId = project.cameraConfig.showTimestampProjectId,
                showTimestampWorkType = project.cameraConfig.showTimestampWorkType,
                showTimestampStretchName = project.cameraConfig.showTimestampStretchName,
                showTimestampNatureOfWork = project.cameraConfig.showTimestampNatureOfWork
            )
            _overlayConfig.value = next
            overlayConfigWriteVersion to next
        }
        val (cameraVersion, nextCameraSettings) = synchronized(cameraSettingsMutationLock) {
            cameraSettingsWriteVersion += 1L
            val next = _cameraSettings.value.copy(
                gpsAccuracyThresholdMeters = gpsCfg.gpsAccuracyThresholdMeters,
                routeMatchingRadiusMeters = gpsCfg.routeMatchingRadiusMeters
            )
            _cameraSettings.value = next
            cameraSettingsWriteVersion to next
        }
        settingsAutoSaveCoordinator.updateCommittedSignature("overlay_config", nextOverlayConfig.hashCode())
        settingsAutoSaveCoordinator.updateCommittedSignature("camera_settings", nextCameraSettings.hashCode())
        preferencesManager.executeSafeEdit {
            try {
                preferencesManager.updateSmartDirectionPreferences(nextDirPrefs)
                preferencesManager.updateCameraSettings(nextCameraSettings)
                preferencesManager.updateOverlayConfig(nextOverlayConfig)
            } finally {
                synchronized(smartDirectionMutationLock) {
                    if (dirVersion > smartDirectionFlushedVersion) {
                        smartDirectionFlushedVersion = dirVersion
                    }
                }
                synchronized(overlayConfigMutationLock) {
                    if (overlayVersion > overlayConfigFlushedVersion) {
                        overlayConfigFlushedVersion = overlayVersion
                    }
                }
                synchronized(cameraSettingsMutationLock) {
                    if (cameraVersion > cameraSettingsFlushedVersion) {
                        cameraSettingsFlushedVersion = cameraVersion
                    }
                }
            }
        }

        // 5. Recompute live chainage match against the newly active project's alignment & calibrations
        val activeRoute = activeRouteData.value?.let { r ->
            project.selectedAlignmentId?.takeIf { it.isNotBlank() }?.let { r.copy(selectedAlignmentId = it) } ?: r
        }
        val refreshedMatch = computeAutoMatchForState(
            loc = locationTracker.locationState.value,
            route = activeRoute,
            calibrations = project.calibrations
        )
        _autoMatchStateFlow.value = refreshedMatch
        syncKmzCalibrationDerivedState(activeRoute, project.calibrations, refreshedMatch)
        CtecsNavigationTelemetryHub.updateTelemetry(matchResult = liveMatchResult.value)
        com.example.widget.CtecsWidgetUpdater.updateAllWidgets(getApplication())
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

    fun isProjectIdAvailable(candidateId: String, excludeInternalId: String? = null): Boolean =
        centralizedProjectRepository.isProjectIdUnique(candidateId, excludeInternalId)

    fun stageAlignmentFromUri(
        uri: Uri,
        displayName: String,
        onComplete: (Result<RouteData>) -> Unit
    ) {
        viewModelScope.launch {
            _isImportingRoute.value = true
            _routeImportError.value = null
            _routeImportStatus.value = "Validating & parsing $displayName..."
            try {
                val result = routeRepository.importRouteFromUri(
                    uri = uri,
                    displayName = displayName,
                    activateImmediately = false,
                    forceNewId = true
                )
                if (result.isSuccess) {
                    val data = result.getOrThrow()
                    _routeImportStatus.value = "Validated '${data.fileName}' (${data.markers.size} markers)"
                } else {
                    _routeImportStatus.value = null
                    _routeImportError.value = result.exceptionOrNull()?.message ?: "Invalid KMZ/KML file"
                }
                onComplete(result)
            } finally {
                _isImportingRoute.value = false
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

    suspend fun activateManagedProjectSync(projectId: String): com.example.model.ManagedProject? {
        if (activeManagedProject.value?.id != projectId) {
            captureLiveStateIntoActiveProject()
        }
        val activated = centralizedProjectRepository.activateProject(projectId) ?: return null
        applyManagedProjectToRuntime(activated)
        return activated
    }

    fun activateManagedProject(projectId: String) {
        viewModelScope.launch {
            val activated = activateManagedProjectSync(projectId)
            if (activated != null) {
                showToast("Active project: ${activated.name}", ToastType.SUCCESS)
                _uiMessages.emit(UiMessage.Success("Activated project '${activated.name}'"))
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
     * Auto-saves Camera Timestamp Metadata visibility (Project ID, Work Type, Stretch Name, Nature of Work)
     * strictly for the currently Active Project ID and updates live Camera/Photo/Video overlay config immediately.
     */
    private fun applyActiveProjectTimestampMetadataVisibilityLocal(
        showProjectId: Boolean? = null,
        showWorkType: Boolean? = null,
        showStretchName: Boolean? = null,
        showNatureOfWork: Boolean? = null
    ): Pair<com.example.model.ManagedProject, Long>? {
        val current = activeManagedProject.value ?: return null
        val nextCameraCfg = current.cameraConfig.copy(
            showProjectInfo = true,
            showTimestampProjectId = showProjectId ?: current.cameraConfig.showTimestampProjectId,
            showTimestampWorkType = showWorkType ?: current.cameraConfig.showTimestampWorkType,
            showTimestampStretchName = showStretchName ?: current.cameraConfig.showTimestampStretchName,
            showTimestampNatureOfWork = showNatureOfWork ?: current.cameraConfig.showTimestampNatureOfWork
        )
        val saved = centralizedProjectRepository.updateProject(current.copy(cameraConfig = nextCameraCfg))
        val (overlayVersion, nextOverlay) = synchronized(overlayConfigMutationLock) {
            overlayConfigWriteVersion += 1L
            val next = _overlayConfig.value.copy(
                showProjectInfo = true,
                showTimestampProjectId = saved.cameraConfig.showTimestampProjectId,
                showTimestampWorkType = saved.cameraConfig.showTimestampWorkType,
                showTimestampStretchName = saved.cameraConfig.showTimestampStretchName,
                showTimestampNatureOfWork = saved.cameraConfig.showTimestampNatureOfWork
            )
            _overlayConfig.value = next
            overlayConfigWriteVersion to next
        }
        settingsAutoSaveCoordinator.updateCommittedSignature("overlay_config", nextOverlay.hashCode())
        return saved to overlayVersion
    }

    suspend fun updateActiveProjectTimestampMetadataVisibilitySync(
        showProjectId: Boolean? = null,
        showWorkType: Boolean? = null,
        showStretchName: Boolean? = null,
        showNatureOfWork: Boolean? = null
    ): com.example.model.ManagedProject? {
        val (saved, overlayVersion) = applyActiveProjectTimestampMetadataVisibilityLocal(
            showProjectId = showProjectId,
            showWorkType = showWorkType,
            showStretchName = showStretchName,
            showNatureOfWork = showNatureOfWork
        ) ?: return null
        preferencesManager.executeSafeEdit {
            try {
                val snapshot = synchronized(overlayConfigMutationLock) { _overlayConfig.value }
                preferencesManager.updateOverlayConfig(snapshot)
            } finally {
                synchronized(overlayConfigMutationLock) {
                    if (overlayVersion > overlayConfigFlushedVersion) {
                        overlayConfigFlushedVersion = overlayVersion
                    }
                }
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
        val (_, overlayVersion) = applyActiveProjectTimestampMetadataVisibilityLocal(
            showProjectId = showProjectId,
            showWorkType = showWorkType,
            showStretchName = showStretchName,
            showNatureOfWork = showNatureOfWork
        ) ?: return
        preferencesManager.launchSafeEdit {
            try {
                val snapshot = synchronized(overlayConfigMutationLock) { _overlayConfig.value }
                preferencesManager.updateOverlayConfig(snapshot)
            } finally {
                synchronized(overlayConfigMutationLock) {
                    if (overlayVersion > overlayConfigFlushedVersion) {
                        overlayConfigFlushedVersion = overlayVersion
                    }
                }
            }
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
                _autoMatchStateFlow.value = computeAutoMatchForState(
                    loc = locationTracker.locationState.value,
                    route = null,
                    calibrations = emptyMap()
                )
                syncKmzCalibrationDerivedState(null, emptyMap())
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
        viewModelScope.launch {
            _isImportingRoute.value = true
            _routeImportError.value = null
            _routeImportStatus.value = "Importing & parsing $displayName..."
            try {
                val isTargetActive = activeManagedProject.value?.id == projectId
                val result = routeRepository.importRouteFromUri(
                    uri = uri,
                    displayName = displayName,
                    activateImmediately = isTargetActive,
                    forceNewId = true
                )
                if (result.isSuccess) {
                    val data = result.getOrThrow()
                    centralizedProjectRepository.attachRouteToProject(
                        projectId = projectId,
                        routeId = data.id,
                        setAsPrimary = true
                    )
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
                    val err = result.exceptionOrNull()?.message ?: "Import failed"
                    _routeImportStatus.value = null
                    _routeImportError.value = err
                    showToast("Import failed: $err", ToastType.ERROR)
                }
                onComplete?.invoke(result)
            } finally {
                _isImportingRoute.value = false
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
        viewModelScope.launch {
            _isImportingRoute.value = true
            _routeImportError.value = null
            _routeImportStatus.value = "Validating replacement alignment $displayName..."
            try {
                val isTargetActive = activeManagedProject.value?.id == projectId
                val result = routeRepository.importRouteFromUri(
                    uri = uri,
                    displayName = displayName,
                    activateImmediately = isTargetActive,
                    forceNewId = true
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
                    val msg = "Replaced alignment with '${newData.fileName}' (${newData.markers.size} markers)"
                    _routeImportStatus.value = msg
                    showToast(msg, ToastType.SUCCESS)
                } else {
                    val err = result.exceptionOrNull()?.message ?: "Replacement failed"
                    _routeImportStatus.value = null
                    _routeImportError.value = err
                    showToast("Replacement failed: $err", ToastType.ERROR)
                }
                onComplete?.invoke(result)
            } finally {
                _isImportingRoute.value = false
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
                showToast("Primary alignment updated", ToastType.SUCCESS)
            } else if (updated != null) {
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

    // =========================================================================
    // SUPABASE INSTALLATION TELEMETRY, TRANSPARENT LOCATION & ADMIN DASHBOARD
    // =========================================================================
    private val installationTelemetryManager =
        com.example.admin.InstallationTelemetryManager(application)
    private val supabaseAdminClient = com.example.admin.SupabaseAdminClient()

    val telemetrySyncStatus: StateFlow<com.example.admin.TelemetrySyncStatus> =
        installationTelemetryManager.syncStatus
    val locationTrackingPrivacyState: StateFlow<com.example.admin.LocationTrackingPrivacyState> =
        installationTelemetryManager.locationPrivacyState
    val adminSession: StateFlow<com.example.admin.AdminSession?> =
        supabaseAdminClient.session

    private val _adminDashboardUiState =
        MutableStateFlow(com.example.admin.AdminDashboardUiState())
    val adminDashboardUiState: StateFlow<com.example.admin.AdminDashboardUiState> =
        _adminDashboardUiState.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            installationTelemetryManager.syncInstallation()
        }
    }

    fun syncInstallationTelemetry(force: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            val privacy = installationTelemetryManager.locationPrivacyState.value
            val fgSample = if (privacy.isOptedIn && installationTelemetryManager.hasLocationPermission()) {
                val pt = locationState.value.point ?: lastValidLocation.value
                if (pt != null && pt.latitude.isFinite() && pt.longitude.isFinite() &&
                    !(pt.latitude == 0.0 && pt.longitude == 0.0)
                ) {
                    com.example.admin.ForegroundLocationSample(
                        latitude = pt.latitude,
                        longitude = pt.longitude,
                        accuracyMeters = locationState.value.accuracy.takeIf { it > 0f },
                        approximateLocation = currentLocationName.value.takeIf { it.isNotBlank() }
                    )
                } else null
            } else null

            installationTelemetryManager.syncInstallation(
                force = force,
                optionalForegroundLocation = fgSample
            )
        }
    }

    fun refreshTelemetryLocationPermissionState() {
        installationTelemetryManager.refreshPermissionState()
    }

    fun setTelemetryLocationOptIn(enabled: Boolean) {
        installationTelemetryManager.setLocationOptIn(enabled)
        if (enabled && installationTelemetryManager.hasLocationPermission()) {
            syncInstallationTelemetry(force = true)
        }
    }

    fun onTelemetryLocationPermissionResult(granted: Boolean) {
        installationTelemetryManager.refreshPermissionState()
        if (granted) {
            installationTelemetryManager.setLocationOptIn(true)
            syncInstallationTelemetry(force = true)
        } else {
            installationTelemetryManager.setLocationOptIn(false)
        }
    }

    fun setTelemetryLocationRetentionDays(days: Int) {
        installationTelemetryManager.updateRetentionDays(days)
        if (installationTelemetryManager.locationPrivacyState.value.isOptedIn &&
            installationTelemetryManager.hasLocationPermission()
        ) {
            syncInstallationTelemetry(force = true)
        }
    }

    fun deleteTelemetryStoredLocation() {
        viewModelScope.launch(Dispatchers.IO) {
            installationTelemetryManager.deleteStoredLocation()
        }
    }

    fun clearAdminAuthError() {
        _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
            authError = null,
            sessionNotice = null
        )
    }

    fun loginAdmin(passcode: String, onAuthenticated: () -> Unit = {}) {
        if (_adminDashboardUiState.value.isAuthenticating) return
        viewModelScope.launch {
            _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
                isAuthenticating = true,
                authError = null,
                sessionNotice = null
            )
            when (val res = supabaseAdminClient.login(passcode)) {
                is com.example.admin.AdminResult.Success -> {
                    _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
                        isAuthenticating = false,
                        authError = null,
                        errorMessage = null
                    )
                    onAuthenticated()
                    refreshAdminDashboard(isPullRefresh = false)
                    refreshAdminChat()
                }
                is com.example.admin.AdminResult.Unauthorized -> {
                    _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
                        isAuthenticating = false,
                        authError = res.message
                    )
                }
                is com.example.admin.AdminResult.Failure -> {
                    _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
                        isAuthenticating = false,
                        authError = res.message
                    )
                }
            }
        }
    }

    fun refreshAdminDashboard(isPullRefresh: Boolean = false) {
        if (supabaseAdminClient.currentActiveSession() == null) {
            _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
                isLoading = false,
                isRefreshing = false,
                sessionNotice = "Session expired. Please sign in again."
            )
            return
        }
        val state = _adminDashboardUiState.value
        viewModelScope.launch {
            _adminDashboardUiState.value = state.copy(
                isLoading = !isPullRefresh && state.snapshot.syncedAtIso == null,
                isRefreshing = isPullRefresh || state.snapshot.syncedAtIso != null,
                errorMessage = null
            )
            when (
                val res = supabaseAdminClient.fetchDashboardSnapshot(
                    dateFilter = state.dateFilter,
                    channelFilter = state.channelFilter,
                    searchQuery = state.searchQuery,
                    sourceFilter = state.sourceFilter
                )
            ) {
                is com.example.admin.AdminResult.Success -> {
                    val activeIds = res.data.installations.map { it.installationId }.toSet()
                    _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
                        isLoading = false,
                        isRefreshing = false,
                        errorMessage = null,
                        snapshot = res.data,
                        selectedInstallationIds = _adminDashboardUiState.value.selectedInstallationIds
                            .intersect(activeIds)
                    )
                }
                is com.example.admin.AdminResult.Unauthorized -> {
                    _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
                        isLoading = false,
                        isRefreshing = false,
                        selectedDeviceDetail = null,
                        sessionNotice = res.message
                    )
                }
                is com.example.admin.AdminResult.Failure -> {
                    _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
                        isLoading = false,
                        isRefreshing = false,
                        errorMessage = res.message
                    )
                }
            }
        }
    }

    fun setAdminDateFilter(filter: com.example.admin.AdminDateFilter) {
        if (_adminDashboardUiState.value.dateFilter == filter) return
        _adminDashboardUiState.value = _adminDashboardUiState.value.copy(dateFilter = filter)
        refreshAdminDashboard(isPullRefresh = true)
    }

    fun setAdminChannelFilter(filter: com.example.admin.AdminChannelFilter) {
        if (_adminDashboardUiState.value.channelFilter == filter) return
        _adminDashboardUiState.value = _adminDashboardUiState.value.copy(channelFilter = filter)
        refreshAdminDashboard(isPullRefresh = true)
    }

    fun setAdminSourceFilter(filter: com.example.admin.AdminSourceFilter) {
        if (_adminDashboardUiState.value.sourceFilter == filter) return
        _adminDashboardUiState.value = _adminDashboardUiState.value.copy(sourceFilter = filter)
        refreshAdminDashboard(isPullRefresh = true)
    }

    fun setAdminSearchQuery(query: String) {
        _adminDashboardUiState.value = _adminDashboardUiState.value.copy(searchQuery = query)
        refreshAdminDashboard(isPullRefresh = true)
    }

    fun toggleAdminDeviceSelection(installationId: String) {
        val current = _adminDashboardUiState.value.selectedInstallationIds
        val next = if (current.contains(installationId)) {
            current - installationId
        } else {
            current + installationId
        }
        _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
            selectedInstallationIds = next,
            deleteStatusMessage = null
        )
    }

    fun selectAllVisibleAdminDevices() {
        val allVisibleIds = _adminDashboardUiState.value.snapshot.installations
            .map { it.installationId }
            .toSet()
        _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
            selectedInstallationIds = allVisibleIds,
            deleteStatusMessage = null
        )
    }

    fun clearAdminDeviceSelection() {
        _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
            selectedInstallationIds = emptySet(),
            showBulkDeleteConfirm = false
        )
    }

    fun requestDeleteAdminDevice(record: com.example.admin.AdminInstallationRecord) {
        _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
            devicePendingDeletion = record,
            deleteStatusMessage = null,
            errorMessage = null
        )
    }

    fun dismissDeleteAdminDeviceConfirmation() {
        if (_adminDashboardUiState.value.isDeletingDevices) return
        _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
            devicePendingDeletion = null
        )
    }

    fun confirmDeleteAdminDevice(installationId: String) {
        val targetId = installationId.trim()
        if (targetId.isEmpty() || _adminDashboardUiState.value.isDeletingDevices) return

        viewModelScope.launch {
            _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
                isDeletingDevices = true,
                errorMessage = null,
                deleteStatusMessage = null
            )
            when (val res = supabaseAdminClient.deleteDevice(targetId)) {
                is com.example.admin.AdminResult.Success -> {
                    applyLocalDeviceDeletion(setOf(targetId))
                    refreshAdminDashboard(isPullRefresh = true)
                }
                is com.example.admin.AdminResult.Unauthorized -> {
                    _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
                        isDeletingDevices = false,
                        devicePendingDeletion = null,
                        selectedDeviceDetail = null,
                        sessionNotice = res.message
                    )
                }
                is com.example.admin.AdminResult.Failure -> {
                    _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
                        isDeletingDevices = false,
                        devicePendingDeletion = null,
                        errorMessage = res.message
                    )
                }
            }
        }
    }

    fun requestBulkDeleteAdminDevices() {
        if (_adminDashboardUiState.value.selectedInstallationIds.isEmpty()) return
        _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
            showBulkDeleteConfirm = true,
            deleteStatusMessage = null,
            errorMessage = null
        )
    }

    fun dismissBulkDeleteAdminDevicesConfirmation() {
        if (_adminDashboardUiState.value.isDeletingDevices) return
        _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
            showBulkDeleteConfirm = false
        )
    }

    fun confirmBulkDeleteAdminDevices() {
        val idsToDelete = _adminDashboardUiState.value.selectedInstallationIds
        if (idsToDelete.isEmpty() || _adminDashboardUiState.value.isDeletingDevices) return

        viewModelScope.launch {
            _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
                isDeletingDevices = true,
                errorMessage = null,
                deleteStatusMessage = null
            )
            when (val res = supabaseAdminClient.deleteDevicesBulk(idsToDelete)) {
                is com.example.admin.AdminResult.Success -> {
                    applyLocalDeviceDeletion(idsToDelete)
                    refreshAdminDashboard(isPullRefresh = true)
                }
                is com.example.admin.AdminResult.Unauthorized -> {
                    _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
                        isDeletingDevices = false,
                        showBulkDeleteConfirm = false,
                        selectedDeviceDetail = null,
                        sessionNotice = res.message
                    )
                }
                is com.example.admin.AdminResult.Failure -> {
                    _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
                        isDeletingDevices = false,
                        showBulkDeleteConfirm = false,
                        errorMessage = res.message
                    )
                }
            }
        }
    }

    fun clearAdminDeleteStatusMessage() {
        _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
            deleteStatusMessage = null
        )
    }

    private fun applyLocalDeviceDeletion(deletedIds: Set<String>) {
        val currentState = _adminDashboardUiState.value
        val currentSnap = currentState.snapshot
        val removedRecords = currentSnap.installations.filter { deletedIds.contains(it.installationId) }
        val remainingInstallations = currentSnap.installations.filterNot { deletedIds.contains(it.installationId) }

        val removedStable = removedRecords.count { !it.releaseChannel.equals("beta", ignoreCase = true) }
        val removedBeta = removedRecords.count { it.releaseChannel.equals("beta", ignoreCase = true) }
        val removedWithLoc = removedRecords.count { it.hasLocation }
        val removedTotal = removedRecords.size.coerceAtLeast(deletedIds.size)

        val oldStats = currentSnap.stats
        val updatedStats = oldStats.copy(
            totalInstallations = (oldStats.totalInstallations - removedTotal).coerceAtLeast(0),
            activeDevices = (oldStats.activeDevices - removedTotal).coerceAtLeast(0),
            stableInstallations = (oldStats.stableInstallations - removedStable).coerceAtLeast(0),
            betaInstallations = (oldStats.betaInstallations - removedBeta).coerceAtLeast(0),
            recentlyActiveDevices = (oldStats.recentlyActiveDevices - removedTotal).coerceAtLeast(0),
            devicesWithAvailableLocation = (oldStats.devicesWithAvailableLocation - removedWithLoc).coerceAtLeast(0)
        )

        val updatedStableTracking = currentSnap.stableTracking.copy(
            totalInstallations = (currentSnap.stableTracking.totalInstallations - removedStable).coerceAtLeast(0),
            activeDevices = (currentSnap.stableTracking.activeDevices - removedStable).coerceAtLeast(0)
        )
        val updatedBetaTracking = currentSnap.betaTracking.copy(
            totalInstallations = (currentSnap.betaTracking.totalInstallations - removedBeta).coerceAtLeast(0),
            activeDevices = (currentSnap.betaTracking.activeDevices - removedBeta).coerceAtLeast(0)
        )

        val nextDetail = currentState.selectedDeviceDetail?.takeUnless {
            deletedIds.contains(it.installationId)
        }

        val countLabel = if (deletedIds.size == 1) "1 device deleted." else "${deletedIds.size} devices deleted."

        _adminDashboardUiState.value = currentState.copy(
            isDeletingDevices = false,
            devicePendingDeletion = null,
            showBulkDeleteConfirm = false,
            selectedDeviceDetail = nextDetail,
            selectedInstallationIds = currentState.selectedInstallationIds - deletedIds,
            deleteStatusMessage = countLabel,
            snapshot = currentSnap.copy(
                stats = updatedStats,
                stableTracking = updatedStableTracking,
                betaTracking = updatedBetaTracking,
                installations = remainingInstallations
            )
        )
    }

    fun requestClearAllAdminStats() {
        if (_adminDashboardUiState.value.isDeletingDevices) return
        _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
            showClearAllStatsConfirm = true,
            deleteStatusMessage = null,
            errorMessage = null
        )
    }

    fun dismissClearAllAdminStatsConfirmation() {
        if (_adminDashboardUiState.value.isDeletingDevices) return
        _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
            showClearAllStatsConfirm = false
        )
    }

    fun confirmClearAllAdminStats() {
        if (_adminDashboardUiState.value.isDeletingDevices) return
        viewModelScope.launch {
            _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
                isDeletingDevices = true,
                errorMessage = null,
                deleteStatusMessage = null
            )
            when (val res = supabaseAdminClient.resetAllInstallations()) {
                is com.example.admin.AdminResult.Success -> {
                    val currentState = _adminDashboardUiState.value
                    val currentSnap = currentState.snapshot
                    val nowIso = res.data ?: currentSnap.syncedAtIso
                    val zeroStats = com.example.admin.AdminOverviewStats()
                    val zeroStable = currentSnap.stableTracking.copy(
                        totalInstallations = 0,
                        newInstallations = 0,
                        activeDevices = 0,
                        upToDateCount = 0,
                        updateAvailableCount = 0,
                        versionBreakdown = emptyList()
                    )
                    val zeroBeta = currentSnap.betaTracking.copy(
                        totalInstallations = 0,
                        newInstallations = 0,
                        activeDevices = 0,
                        upToDateCount = 0,
                        updateAvailableCount = 0,
                        versionBreakdown = emptyList()
                    )
                    _adminDashboardUiState.value = currentState.copy(
                        isDeletingDevices = false,
                        showClearAllStatsConfirm = false,
                        showBulkDeleteConfirm = false,
                        devicePendingDeletion = null,
                        selectedDeviceDetail = null,
                        selectedInstallationIds = emptySet(),
                        deleteStatusMessage = "All installation statistics cleared. Tracking starts from now only.",
                        snapshot = currentSnap.copy(
                            stats = zeroStats,
                            stableTracking = zeroStable,
                            betaTracking = zeroBeta,
                            installations = emptyList(),
                            syncedAtIso = nowIso,
                            statsResetAtIso = nowIso
                        )
                    )
                    refreshAdminDashboard(isPullRefresh = true)
                }
                is com.example.admin.AdminResult.Unauthorized -> {
                    _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
                        isDeletingDevices = false,
                        showClearAllStatsConfirm = false,
                        selectedDeviceDetail = null,
                        sessionNotice = res.message
                    )
                }
                is com.example.admin.AdminResult.Failure -> {
                    _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
                        isDeletingDevices = false,
                        showClearAllStatsConfirm = false,
                        errorMessage = res.message
                    )
                }
            }
        }
    }

    fun openAdminDeviceDetail(record: com.example.admin.AdminInstallationRecord) {
        _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
            selectedDeviceDetail = record,
            isLoadingDeviceDetail = true,
            deviceDetailError = null
        )
        viewModelScope.launch {
            when (val res = supabaseAdminClient.fetchDeviceDetail(record.installationId)) {
                is com.example.admin.AdminResult.Success -> {
                    _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
                        selectedDeviceDetail = res.data,
                        isLoadingDeviceDetail = false,
                        deviceDetailError = null
                    )
                }
                is com.example.admin.AdminResult.Unauthorized -> {
                    _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
                        selectedDeviceDetail = null,
                        isLoadingDeviceDetail = false,
                        sessionNotice = res.message
                    )
                }
                is com.example.admin.AdminResult.Failure -> {
                    _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
                        isLoadingDeviceDetail = false,
                        deviceDetailError = res.message
                    )
                }
            }
        }
    }

    fun dismissAdminDeviceDetail() {
        _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
            selectedDeviceDetail = null,
            isLoadingDeviceDetail = false,
            deviceDetailError = null
        )
    }

    fun deleteAdminDeviceLocation(installationId: String) {
        viewModelScope.launch {
            _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
                isLoadingDeviceDetail = true,
                deviceDetailError = null
            )
            when (val res = supabaseAdminClient.deleteDeviceLocation(installationId)) {
                is com.example.admin.AdminResult.Success -> {
                    val updatedDetail = _adminDashboardUiState.value.selectedDeviceDetail?.let {
                        if (it.installationId == installationId) {
                            it.copy(hasLocation = false, location = null)
                        } else it
                    }
                    _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
                        selectedDeviceDetail = updatedDetail,
                        isLoadingDeviceDetail = false
                    )
                    refreshAdminDashboard(isPullRefresh = true)
                }
                is com.example.admin.AdminResult.Unauthorized -> {
                    _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
                        selectedDeviceDetail = null,
                        isLoadingDeviceDetail = false,
                        sessionNotice = res.message
                    )
                }
                is com.example.admin.AdminResult.Failure -> {
                    _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
                        isLoadingDeviceDetail = false,
                        deviceDetailError = res.message
                    )
                }
            }
        }
    }

    fun changeAdminPasscode(currentPasscode: String, newPasscode: String) {
        viewModelScope.launch {
            _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
                isChangingPasscode = true,
                passcodeChangeError = null,
                passcodeChangeSuccess = null
            )
            when (val res = supabaseAdminClient.changePasscode(currentPasscode, newPasscode)) {
                is com.example.admin.AdminResult.Success -> {
                    _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
                        isChangingPasscode = false,
                        passcodeChangeError = null,
                        passcodeChangeSuccess = "Administrator passcode updated successfully."
                    )
                }
                is com.example.admin.AdminResult.Unauthorized -> {
                    _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
                        isChangingPasscode = false,
                        passcodeChangeError = res.message
                    )
                }
                is com.example.admin.AdminResult.Failure -> {
                    _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
                        isChangingPasscode = false,
                        passcodeChangeError = res.message
                    )
                }
            }
        }
    }

    fun clearAdminPasscodeStatus() {
        _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
            passcodeChangeError = null,
            passcodeChangeSuccess = null
        )
    }

    fun logoutAdmin() {
        viewModelScope.launch {
            supabaseAdminClient.logout()
            _adminDashboardUiState.value = com.example.admin.AdminDashboardUiState()
            _adminChatUiState.value = com.example.chat.AdminChatUiState()
        }
    }

    // =========================================================================
    // CTECS BUILT-IN PUBLIC & PRIVATE CHAT SYSTEM + ADMIN CHAT MANAGEMENT
    // =========================================================================
    private val chatRepository = com.example.chat.ChatRepository(
        context = application,
        installationIdProvider = { installationTelemetryManager.getOrCreateInstallationId() }
    )
    private val chatNotificationManager = com.example.chat.ChatNotificationManager(application)

    private val _userChatUiState = MutableStateFlow(
        com.example.chat.UserChatUiState(
            installationId = chatRepository.getInstallationId(),
            displayName = chatRepository.getSavedDisplayName(),
            hasEnteredChat = chatRepository.hasEnteredChat(),
            pendingOfflineCount = chatRepository.getPendingOfflineCount(),
            notificationsEnabled = chatNotificationManager.isEnabled(),
            publicMessages = chatRepository.getCachedPublicMessages(),
            privateMessages = chatRepository.getCachedPrivateMessages()
        )
    )
    val userChatUiState: StateFlow<com.example.chat.UserChatUiState> = _userChatUiState.asStateFlow()

    private val _adminChatUiState = MutableStateFlow(com.example.chat.AdminChatUiState())
    val adminChatUiState: StateFlow<com.example.chat.AdminChatUiState> = _adminChatUiState.asStateFlow()

    private val _pendingOpenAdminChat = MutableStateFlow(false)
    val pendingOpenAdminChat: StateFlow<Boolean> = _pendingOpenAdminChat.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            pollChatUnreadAndNotify()
        }
    }

    fun consumePendingOpenAdminChat() {
        _pendingOpenAdminChat.value = false
    }

    fun openChatFromNotification(sectionKey: String) {
        when (sectionKey) {
            com.example.chat.ChatNotificationManager.SECTION_ADMIN_CHAT -> {
                _pendingOpenAdminChat.value = true
                setTab(AppTab.SETTINGS)
            }
            com.example.chat.ChatNotificationManager.SECTION_PRIVATE -> {
                _userChatUiState.update {
                    it.copy(
                        activeNavTab = com.example.chat.ChatNavTab.PRIVATE,
                        activeSection = com.example.chat.ChatSection.PRIVATE
                    )
                }
                setTab(AppTab.CHAT)
                refreshCurrentChat(silent = false)
            }
            else -> {
                _userChatUiState.update {
                    it.copy(
                        activeNavTab = com.example.chat.ChatNavTab.PUBLIC,
                        activeSection = com.example.chat.ChatSection.PUBLIC
                    )
                }
                setTab(AppTab.CHAT)
                refreshCurrentChat(silent = false)
            }
        }
    }

    fun enterChat(displayName: String) {
        val trimmed = displayName.trim()
        if (trimmed.length < 2) {
            _userChatUiState.update { it.copy(errorMessage = "Enter at least 2 characters.") }
            return
        }
        if (com.example.chat.ChatNameValidator.isReservedAdminDisplayName(trimmed)) {
            _userChatUiState.update { it.copy(errorMessage = "Reserved for Admin.") }
            return
        }
        viewModelScope.launch {
            _userChatUiState.update { it.copy(isLoading = true, errorMessage = null, statusNotice = null) }
            when (val res = chatRepository.enterChatWithDisplayName(trimmed)) {
                is com.example.admin.AdminResult.Success -> {
                    _userChatUiState.update {
                        it.copy(
                            displayName = chatRepository.getSavedDisplayName(),
                            hasEnteredChat = true,
                            isLoading = false,
                            errorMessage = null,
                            unreadPrivateCount = res.data
                        )
                    }
                    refreshCurrentChat(silent = false)
                }
                is com.example.admin.AdminResult.Unauthorized -> {
                    _userChatUiState.update {
                        it.copy(
                            displayName = chatRepository.getSavedDisplayName(),
                            hasEnteredChat = chatRepository.hasEnteredChat(),
                            isLoading = false,
                            errorMessage = res.message
                        )
                    }
                }
                is com.example.admin.AdminResult.Failure -> {
                    if (res.message.contains("reserved", ignoreCase = true)) {
                        _userChatUiState.update { it.copy(isLoading = false, errorMessage = res.message) }
                    } else {
                        chatRepository.saveDisplayNameLocally(trimmed)
                        _userChatUiState.update {
                            it.copy(
                                displayName = chatRepository.getSavedDisplayName(),
                                hasEnteredChat = true,
                                isLoading = false,
                                errorMessage = res.message,
                                statusNotice = null
                            )
                        }
                    }
                }
            }
        }
    }

    fun setChatNavTab(tab: com.example.chat.ChatNavTab) {
        val nextSection = if (tab == com.example.chat.ChatNavTab.PRIVATE) {
            com.example.chat.ChatSection.PRIVATE
        } else {
            com.example.chat.ChatSection.PUBLIC
        }
        _userChatUiState.update {
            it.copy(
                activeNavTab = tab,
                activeSection = nextSection,
                replyingTo = null,
                editingMessage = null,
                errorMessage = null
            )
        }
        if (supabaseAdminClient.currentActiveSession() != null) {
            val adminTab = if (tab == com.example.chat.ChatNavTab.PUBLIC) {
                com.example.chat.AdminChatTab.PUBLIC
            } else {
                com.example.chat.AdminChatTab.PRIVATE
            }
            _adminChatUiState.update {
                it.copy(
                    activeTab = adminTab,
                    selectedConversation = null,
                    replyingTo = null,
                    editingMessage = null,
                    errorMessage = null
                )
            }
            refreshAdminChatUnified(silent = false)
        } else {
            refreshCurrentChat(silent = false)
        }
    }

    fun setChatSearchQuery(query: String) {
        _userChatUiState.update { it.copy(searchQuery = query) }
        _adminChatUiState.update { it.copy(searchQuery = query) }
        if (supabaseAdminClient.currentActiveSession() != null) {
            refreshAdminChatUnified(silent = true)
        }
    }

    fun setChatSection(section: com.example.chat.ChatSection) {
        setChatNavTab(
            if (section == com.example.chat.ChatSection.PRIVATE) com.example.chat.ChatNavTab.PRIVATE
            else com.example.chat.ChatNavTab.PUBLIC
        )
    }

    fun refreshCurrentChat(silent: Boolean = false) {
        if (!_userChatUiState.value.hasEnteredChat) return
        val navTab = _userChatUiState.value.activeNavTab
        viewModelScope.launch {
            if (!silent) {
                _userChatUiState.update { it.copy(isLoading = true, errorMessage = null) }
            }
            if (navTab == com.example.chat.ChatNavTab.PRIVATE) {
                when (val res = chatRepository.fetchPrivateConversation(markRead = true)) {
                    is com.example.admin.AdminResult.Success -> {
                        _userChatUiState.update {
                            it.copy(
                                isLoading = false,
                                errorMessage = null,
                                privateConversation = res.data.conversation,
                                privateMessages = res.data.messages,
                                privateTypingUsers = res.data.typingUsers,
                                unreadPrivateCount = 0,
                                pendingOfflineCount = chatRepository.getPendingOfflineCount()
                            )
                        }
                    }
                    is com.example.admin.AdminResult.Unauthorized -> {
                        _userChatUiState.update { it.copy(isLoading = false, errorMessage = res.message) }
                    }
                    is com.example.admin.AdminResult.Failure -> {
                        _userChatUiState.update {
                            it.copy(
                                isLoading = false,
                                errorMessage = if (!silent) res.message else it.errorMessage,
                                privateMessages = chatRepository.getCachedPrivateMessages(),
                                pendingOfflineCount = chatRepository.getPendingOfflineCount()
                            )
                        }
                    }
                }
            } else {
                when (val res = chatRepository.fetchPublicMessages()) {
                    is com.example.admin.AdminResult.Success -> {
                        _userChatUiState.update {
                            it.copy(
                                isLoading = false,
                                errorMessage = null,
                                publicMessages = res.data.messages,
                                publicTypingUsers = res.data.typingUsers,
                                onlineUsersCount = res.data.onlineUsersCount,
                                unreadPrivateCount = res.data.unreadPrivateCount,
                                privateConversation = res.data.privateConversation ?: it.privateConversation,
                                pendingOfflineCount = chatRepository.getPendingOfflineCount()
                            )
                        }
                    }
                    is com.example.admin.AdminResult.Unauthorized -> {
                        _userChatUiState.update { it.copy(isLoading = false, errorMessage = res.message) }
                    }
                    is com.example.admin.AdminResult.Failure -> {
                        _userChatUiState.update {
                            it.copy(
                                isLoading = false,
                                errorMessage = if (!silent) res.message else it.errorMessage,
                                publicMessages = chatRepository.getCachedPublicMessages(),
                                pendingOfflineCount = chatRepository.getPendingOfflineCount()
                            )
                        }
                    }
                }
            }
        }
    }

    fun sendChatMessage(content: String) {
        val state = _userChatUiState.value
        val clean = content.trim()
        val att = state.pendingAttachment
        if (clean.isEmpty() && att == null) return
        val replyTo = state.replyingTo
        val section = state.activeSection

        viewModelScope.launch {
            _userChatUiState.update {
                it.copy(
                    isSending = true,
                    errorMessage = null,
                    replyingTo = null,
                    pendingAttachment = null
                )
            }
            when (val res = chatRepository.sendMessage(section, clean, replyTo, att)) {
                is com.example.admin.AdminResult.Success -> {
                    val sent = res.data
                    _userChatUiState.update { cur ->
                        val nextPublic = if (section == com.example.chat.ChatSection.PUBLIC) {
                            cur.publicMessages + sent
                        } else cur.publicMessages
                        val nextPrivate = if (section == com.example.chat.ChatSection.PRIVATE) {
                            cur.privateMessages + sent
                        } else cur.privateMessages
                        cur.copy(
                            isSending = false,
                            publicMessages = nextPublic,
                            privateMessages = nextPrivate,
                            pendingOfflineCount = chatRepository.getPendingOfflineCount(),
                            statusNotice = if (sent.isPendingOffline) {
                                "Queued offline — will send automatically when back online."
                            } else null
                        )
                    }
                    if (!sent.isPendingOffline) {
                        refreshCurrentChat(silent = true)
                    }
                }
                is com.example.admin.AdminResult.Unauthorized -> {
                    _userChatUiState.update { it.copy(isSending = false, errorMessage = res.message) }
                }
                is com.example.admin.AdminResult.Failure -> {
                    _userChatUiState.update { it.copy(isSending = false, errorMessage = res.message) }
                }
            }
        }
    }

    fun setChatReplyTo(message: com.example.chat.ChatMessage?) {
        _userChatUiState.update { it.copy(replyingTo = message, editingMessage = null) }
    }

    fun startEditChatMessage(message: com.example.chat.ChatMessage) {
        _userChatUiState.update { it.copy(editingMessage = message, replyingTo = null) }
    }

    fun cancelChatReplyOrEdit() {
        _userChatUiState.update { it.copy(replyingTo = null, editingMessage = null) }
    }

    fun submitEditChatMessage(newContent: String) {
        val editing = _userChatUiState.value.editingMessage ?: return
        val section = _userChatUiState.value.activeSection
        val clean = newContent.trim()
        if (clean.isEmpty()) return

        viewModelScope.launch {
            _userChatUiState.update { it.copy(isSending = true, editingMessage = null, errorMessage = null) }
            when (val res = chatRepository.editOwnMessage(section, editing.id, clean)) {
                is com.example.admin.AdminResult.Success -> {
                    _userChatUiState.update { it.copy(isSending = false) }
                    refreshCurrentChat(silent = true)
                }
                is com.example.admin.AdminResult.Unauthorized -> {
                    _userChatUiState.update { it.copy(isSending = false, errorMessage = res.message) }
                }
                is com.example.admin.AdminResult.Failure -> {
                    _userChatUiState.update { it.copy(isSending = false, errorMessage = res.message) }
                }
            }
        }
    }

    fun deleteOwnChatMessage(message: com.example.chat.ChatMessage) {
        val section = _userChatUiState.value.activeSection
        viewModelScope.launch {
            when (val res = chatRepository.deleteOwnMessage(section, message.id)) {
                is com.example.admin.AdminResult.Success -> {
                    showToast("Message deleted")
                    refreshCurrentChat(silent = true)
                }
                is com.example.admin.AdminResult.Unauthorized -> {
                    _userChatUiState.update { it.copy(errorMessage = res.message) }
                }
                is com.example.admin.AdminResult.Failure -> {
                    _userChatUiState.update { it.copy(errorMessage = res.message) }
                }
            }
        }
    }

    fun deleteOwnPrivateConversation() {
        viewModelScope.launch {
            when (val res = chatRepository.deleteOwnPrivateConversation()) {
                is com.example.admin.AdminResult.Success -> {
                    _userChatUiState.update {
                        it.copy(
                            privateConversation = null,
                            privateMessages = emptyList(),
                            unreadPrivateCount = 0
                        )
                    }
                    showToast("Conversation deleted")
                }
                is com.example.admin.AdminResult.Unauthorized -> {
                    _userChatUiState.update { it.copy(errorMessage = res.message) }
                }
                is com.example.admin.AdminResult.Failure -> {
                    _userChatUiState.update { it.copy(errorMessage = res.message) }
                }
            }
        }
    }

    fun reportChatMessage(message: com.example.chat.ChatMessage, reason: String) {
        val section = _userChatUiState.value.activeSection
        viewModelScope.launch {
            when (val res = chatRepository.reportMessage(section, message.id, reason)) {
                is com.example.admin.AdminResult.Success -> {
                    showToast("Message reported")
                }
                is com.example.admin.AdminResult.Unauthorized -> {
                    _userChatUiState.update { it.copy(errorMessage = res.message) }
                }
                is com.example.admin.AdminResult.Failure -> {
                    _userChatUiState.update { it.copy(errorMessage = res.message) }
                }
            }
        }
    }

    fun setChatPendingAttachment(attachment: com.example.chat.PendingChatAttachment?) {
        _userChatUiState.update { it.copy(pendingAttachment = attachment) }
    }

    fun toggleChatNotifications(enabled: Boolean) {
        chatNotificationManager.setEnabled(enabled)
        _userChatUiState.update { it.copy(notificationsEnabled = enabled) }
    }

    fun sendChatTyping(isTyping: Boolean, isAdminMode: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            if (isAdminMode) {
                val token = supabaseAdminClient.currentActiveSession()?.sessionToken ?: return@launch
                val selectedConv = _adminChatUiState.value.selectedConversation
                val scope = if (selectedConv != null) "private" else "public"
                chatRepository.adminSetTyping(token, scope, selectedConv?.id, isTyping)
            } else {
                val section = _userChatUiState.value.activeSection
                chatRepository.sendTypingStatus(section, isTyping)
            }
        }
    }

    fun togglePinOwnPrivateMessage(message: com.example.chat.ChatMessage) {
        viewModelScope.launch {
            when (val res = chatRepository.togglePinOwnPrivateMessage(message.id, !message.isPinned)) {
                is com.example.admin.AdminResult.Success -> {
                    showToast(if (!message.isPinned) "Pinned" else "Unpinned")
                    refreshCurrentChat(silent = true)
                }
                is com.example.admin.AdminResult.Unauthorized -> {
                    _userChatUiState.update { it.copy(errorMessage = res.message) }
                }
                is com.example.admin.AdminResult.Failure -> {
                    _userChatUiState.update { it.copy(errorMessage = res.message) }
                }
            }
        }
    }

    fun forwardChatMessageToPublic(message: com.example.chat.ChatMessage, isAdminMode: Boolean) {
        viewModelScope.launch {
            if (isAdminMode) {
                val token = activeAdminTokenOrNotify() ?: return@launch
                when (
                    val res = chatRepository.adminSendPublicAnnouncement(
                        adminToken = token,
                        content = message.content,
                        isAnnouncement = false,
                        isPinned = false,
                        forwardedFromSender = message.senderName
                    )
                ) {
                    is com.example.admin.AdminResult.Success -> {
                        showToast("Forwarded to Public")
                        refreshAdminChatUnified(silent = true)
                    }
                    is com.example.admin.AdminResult.Unauthorized -> {
                        handleAdminChatUnauthorized(res.message)
                    }
                    is com.example.admin.AdminResult.Failure -> {
                        _adminChatUiState.update { it.copy(errorMessage = res.message) }
                    }
                }
            } else {
                when (
                    val res = chatRepository.sendMessage(
                        scope = com.example.chat.ChatSection.PUBLIC,
                        content = message.content,
                        forwardedFromSender = message.senderName
                    )
                ) {
                    is com.example.admin.AdminResult.Success -> {
                        showToast("Forwarded to Public")
                        refreshCurrentChat(silent = true)
                    }
                    is com.example.admin.AdminResult.Unauthorized -> {
                        _userChatUiState.update { it.copy(errorMessage = res.message) }
                    }
                    is com.example.admin.AdminResult.Failure -> {
                        _userChatUiState.update { it.copy(errorMessage = res.message) }
                    }
                }
            }
        }
    }

    fun forwardChatMessageToPrivate(
        message: com.example.chat.ChatMessage,
        targetConversationId: String?,
        isAdminMode: Boolean
    ) {
        viewModelScope.launch {
            if (isAdminMode && !targetConversationId.isNullOrBlank()) {
                val token = activeAdminTokenOrNotify() ?: return@launch
                when (
                    val res = chatRepository.adminReplyPrivate(
                        adminToken = token,
                        conversationId = targetConversationId,
                        content = message.content,
                        forwardedFromSender = message.senderName
                    )
                ) {
                    is com.example.admin.AdminResult.Success -> {
                        showToast("Forwarded")
                        refreshAdminChatUnified(silent = true)
                    }
                    is com.example.admin.AdminResult.Unauthorized -> {
                        handleAdminChatUnauthorized(res.message)
                    }
                    is com.example.admin.AdminResult.Failure -> {
                        _adminChatUiState.update { it.copy(errorMessage = res.message) }
                    }
                }
            } else {
                when (
                    val res = chatRepository.sendMessage(
                        scope = com.example.chat.ChatSection.PRIVATE,
                        content = message.content,
                        forwardedFromSender = message.senderName
                    )
                ) {
                    is com.example.admin.AdminResult.Success -> {
                        showToast("Forwarded to Admin")
                        refreshCurrentChat(silent = true)
                    }
                    is com.example.admin.AdminResult.Unauthorized -> {
                        _userChatUiState.update { it.copy(errorMessage = res.message) }
                    }
                    is com.example.admin.AdminResult.Failure -> {
                        _userChatUiState.update { it.copy(errorMessage = res.message) }
                    }
                }
            }
        }
    }

    fun pollChatUnreadAndNotify() {
        viewModelScope.launch(Dispatchers.IO) {
            if (chatRepository.hasEnteredChat()) {
                val res = chatRepository.pollUnread()
                if (res is com.example.admin.AdminResult.Success) {
                    val data = res.data
                    _userChatUiState.update {
                        it.copy(
                            unreadPrivateCount = data.unreadPrivateCount,
                            onlineUsersCount = data.onlineUsersCount
                        )
                    }
                    if (data.unreadPrivateCount > 0 && !data.latestAdminReplyId.isNullOrBlank()) {
                        chatNotificationManager.notifyPrivateAdminReply(
                            messageId = data.latestAdminReplyId,
                            messagePreview = data.latestAdminReplyContent ?: "New private reply from Admin",
                            unreadCount = data.unreadPrivateCount
                        )
                    }
                }
            }
        }
    }

    // --- Admin Chat Management ViewModel Actions ---

    private fun handleAdminChatUnauthorized(message: String) {
        supabaseAdminClient.clearSessionLocally()
        _adminChatUiState.update {
            it.copy(
                isLoading = false,
                isSubmitting = false,
                errorMessage = message.ifBlank { "Admin session expired. Please unlock again." }
            )
        }
        _adminDashboardUiState.value = _adminDashboardUiState.value.copy(
            sessionNotice = message.ifBlank { "Admin session expired. Please unlock again." }
        )
    }

    private fun activeAdminTokenOrNotify(): String? {
        val token = supabaseAdminClient.currentActiveSession()?.sessionToken
        if (token.isNullOrBlank()) {
            handleAdminChatUnauthorized("Admin session expired. Please unlock again.")
            return null
        }
        return token
    }

    fun refreshAdminChatUnified(silent: Boolean = false) {
        val token = activeAdminTokenOrNotify() ?: return
        val cur = _adminChatUiState.value
        val navTab = _userChatUiState.value.activeNavTab
        viewModelScope.launch {
            if (!silent) {
                _adminChatUiState.update { it.copy(isLoading = true, errorMessage = null) }
            }
            when (val overviewRes = chatRepository.adminFetchOverview(token)) {
                is com.example.admin.AdminResult.Success -> {
                    val ov = overviewRes.data
                    _adminChatUiState.update { it.copy(overview = ov) }
                    if (ov.unreadPrivateMessages > 0) {
                        chatNotificationManager.notifyAdminNewChatActivity(
                            dedupKey = "unread_${ov.unreadPrivateMessages}_${ov.totalPrivateConversations}",
                            title = "CTECS Chat: ${ov.unreadPrivateMessages} unread",
                            body = "Open Chat to respond."
                        )
                    }
                }
                is com.example.admin.AdminResult.Unauthorized -> {
                    handleAdminChatUnauthorized(overviewRes.message)
                    return@launch
                }
                is com.example.admin.AdminResult.Failure -> {
                    if (!silent) {
                        _adminChatUiState.update { it.copy(errorMessage = overviewRes.message) }
                    }
                }
            }

            val selected = _adminChatUiState.value.selectedConversation
            if (selected != null) {
                when (val msgRes = chatRepository.adminFetchPrivateMessages(token, selected.id)) {
                    is com.example.admin.AdminResult.Success -> {
                        _adminChatUiState.update {
                            it.copy(
                                isLoading = false,
                                errorMessage = null,
                                selectedConversation = msgRes.data.conversation ?: selected,
                                selectedConversationMessages = msgRes.data.messages,
                                selectedConversationTypingUsers = msgRes.data.typingUsers
                            )
                        }
                    }
                    is com.example.admin.AdminResult.Unauthorized -> {
                        handleAdminChatUnauthorized(msgRes.message)
                    }
                    is com.example.admin.AdminResult.Failure -> {
                        _adminChatUiState.update { it.copy(isLoading = false, errorMessage = msgRes.message) }
                    }
                }
                return@launch
            }

            val latestCur = _adminChatUiState.value
            val shouldLoadPublic =
                navTab == com.example.chat.ChatNavTab.CHATS ||
                    navTab == com.example.chat.ChatNavTab.PUBLIC ||
                    latestCur.activeTab == com.example.chat.AdminChatTab.PUBLIC
            val shouldLoadPrivate =
                navTab == com.example.chat.ChatNavTab.CHATS ||
                    navTab == com.example.chat.ChatNavTab.PRIVATE ||
                    latestCur.activeTab == com.example.chat.AdminChatTab.PRIVATE
            val shouldLoadReports = latestCur.activeTab == com.example.chat.AdminChatTab.REPORTS

            if (shouldLoadPublic) {
                when (val pubRes = chatRepository.adminFetchPublicFeed(token, latestCur.searchQuery)) {
                    is com.example.admin.AdminResult.Success -> {
                        _adminChatUiState.update {
                            it.copy(
                                isLoading = false,
                                errorMessage = null,
                                publicMessages = pubRes.data.messages,
                                publicTypingUsers = pubRes.data.typingUsers
                            )
                        }
                    }
                    is com.example.admin.AdminResult.Unauthorized -> {
                        handleAdminChatUnauthorized(pubRes.message)
                        return@launch
                    }
                    is com.example.admin.AdminResult.Failure -> {
                        _adminChatUiState.update { it.copy(isLoading = false, errorMessage = pubRes.message) }
                    }
                }
            }

            if (shouldLoadPrivate) {
                when (val convRes = chatRepository.adminFetchPrivateConversations(token, latestCur.filter, latestCur.searchQuery)) {
                    is com.example.admin.AdminResult.Success -> {
                        _adminChatUiState.update {
                            it.copy(isLoading = false, errorMessage = null, privateConversations = convRes.data)
                        }
                    }
                    is com.example.admin.AdminResult.Unauthorized -> {
                        handleAdminChatUnauthorized(convRes.message)
                        return@launch
                    }
                    is com.example.admin.AdminResult.Failure -> {
                        _adminChatUiState.update { it.copy(isLoading = false, errorMessage = convRes.message) }
                    }
                }
            }

            if (shouldLoadReports) {
                when (val repRes = chatRepository.adminFetchReports(token)) {
                    is com.example.admin.AdminResult.Success -> {
                        _adminChatUiState.update {
                            it.copy(isLoading = false, errorMessage = null, reports = repRes.data)
                        }
                    }
                    is com.example.admin.AdminResult.Unauthorized -> {
                        handleAdminChatUnauthorized(repRes.message)
                        return@launch
                    }
                    is com.example.admin.AdminResult.Failure -> {
                        _adminChatUiState.update { it.copy(isLoading = false, errorMessage = repRes.message) }
                    }
                }
            }
        }
    }

    fun refreshAdminReports() {
        val token = activeAdminTokenOrNotify() ?: return
        viewModelScope.launch {
            when (val res = chatRepository.adminFetchReports(token)) {
                is com.example.admin.AdminResult.Success -> {
                    _adminChatUiState.update { it.copy(reports = res.data) }
                }
                is com.example.admin.AdminResult.Unauthorized -> {
                    handleAdminChatUnauthorized(res.message)
                }
                is com.example.admin.AdminResult.Failure -> {
                    _adminChatUiState.update { it.copy(errorMessage = res.message) }
                }
            }
        }
    }

    fun setAdminChatReplyTo(message: com.example.chat.ChatMessage?) {
        _adminChatUiState.update { it.copy(replyingTo = message, editingMessage = null) }
    }

    fun startAdminEditChatMessage(message: com.example.chat.ChatMessage) {
        _adminChatUiState.update { it.copy(editingMessage = message, replyingTo = null) }
    }

    fun cancelAdminReplyOrEdit() {
        _adminChatUiState.update { it.copy(replyingTo = null, editingMessage = null) }
    }

    fun setAdminPendingAttachment(attachment: com.example.chat.PendingChatAttachment?) {
        _adminChatUiState.update { it.copy(pendingAttachment = attachment) }
    }

    fun adminSubmitEditChatMessage(newContent: String) {
        val editing = _adminChatUiState.value.editingMessage ?: return
        _adminChatUiState.update { it.copy(editingMessage = null) }
        adminEditChatMessage(editing.scope, editing.id, newContent)
    }

    fun refreshAdminChat(silent: Boolean = false) {
        val token = activeAdminTokenOrNotify() ?: return
        val cur = _adminChatUiState.value
        val hasLoadedData = when {
            cur.selectedConversation != null -> cur.selectedConversationMessages.isNotEmpty()
            cur.activeTab == com.example.chat.AdminChatTab.PRIVATE -> cur.privateConversations.isNotEmpty()
            cur.activeTab == com.example.chat.AdminChatTab.PUBLIC -> cur.publicMessages.isNotEmpty()
            cur.activeTab == com.example.chat.AdminChatTab.REPORTS -> cur.reports.isNotEmpty()
            else -> false
        }
        viewModelScope.launch {
            if (!silent && !hasLoadedData) {
                _adminChatUiState.update { it.copy(isLoading = true, errorMessage = null) }
            }
            when (val overviewRes = chatRepository.adminFetchOverview(token)) {
                is com.example.admin.AdminResult.Success -> {
                    val ov = overviewRes.data
                    _adminChatUiState.update { it.copy(overview = ov) }
                    if (ov.unreadPrivateMessages > 0) {
                        chatNotificationManager.notifyAdminNewChatActivity(
                            dedupKey = "unread_${ov.unreadPrivateMessages}_${ov.totalPrivateConversations}",
                            title = "CTECS Chat: ${ov.unreadPrivateMessages} unread private message(s)",
                            body = "Open Chat to respond."
                        )
                    }
                }
                is com.example.admin.AdminResult.Unauthorized -> {
                    handleAdminChatUnauthorized(overviewRes.message)
                    return@launch
                }
                is com.example.admin.AdminResult.Failure -> {
                    if (!silent) {
                        _adminChatUiState.update { it.copy(errorMessage = overviewRes.message) }
                    }
                }
            }

            val selected = _adminChatUiState.value.selectedConversation
            if (selected != null) {
                when (val msgRes = chatRepository.adminFetchPrivateMessages(token, selected.id)) {
                    is com.example.admin.AdminResult.Success -> {
                        _adminChatUiState.update {
                            it.copy(
                                isLoading = false,
                                errorMessage = null,
                                selectedConversation = msgRes.data.conversation ?: selected,
                                selectedConversationMessages = msgRes.data.messages,
                                selectedConversationTypingUsers = msgRes.data.typingUsers
                            )
                        }
                    }
                    is com.example.admin.AdminResult.Unauthorized -> {
                        handleAdminChatUnauthorized(msgRes.message)
                    }
                    is com.example.admin.AdminResult.Failure -> {
                        _adminChatUiState.update { it.copy(isLoading = false, errorMessage = msgRes.message) }
                    }
                }
                return@launch
            }

            when (cur.activeTab) {
                com.example.chat.AdminChatTab.PRIVATE -> {
                    when (val res = chatRepository.adminFetchPrivateConversations(token, cur.filter, cur.searchQuery)) {
                        is com.example.admin.AdminResult.Success -> {
                            _adminChatUiState.update {
                                it.copy(isLoading = false, errorMessage = null, privateConversations = res.data)
                            }
                        }
                        is com.example.admin.AdminResult.Unauthorized -> {
                            handleAdminChatUnauthorized(res.message)
                        }
                        is com.example.admin.AdminResult.Failure -> {
                            _adminChatUiState.update { it.copy(isLoading = false, errorMessage = res.message) }
                        }
                    }
                }
                com.example.chat.AdminChatTab.PUBLIC -> {
                    when (val res = chatRepository.adminFetchPublicFeed(token, cur.searchQuery)) {
                        is com.example.admin.AdminResult.Success -> {
                            _adminChatUiState.update {
                                it.copy(
                                    isLoading = false,
                                    errorMessage = null,
                                    publicMessages = res.data.messages,
                                    publicTypingUsers = res.data.typingUsers
                                )
                            }
                        }
                        is com.example.admin.AdminResult.Unauthorized -> {
                            handleAdminChatUnauthorized(res.message)
                        }
                        is com.example.admin.AdminResult.Failure -> {
                            _adminChatUiState.update { it.copy(isLoading = false, errorMessage = res.message) }
                        }
                    }
                }
                com.example.chat.AdminChatTab.REPORTS -> {
                    when (val res = chatRepository.adminFetchReports(token)) {
                        is com.example.admin.AdminResult.Success -> {
                            _adminChatUiState.update {
                                it.copy(isLoading = false, errorMessage = null, reports = res.data)
                            }
                        }
                        is com.example.admin.AdminResult.Unauthorized -> {
                            handleAdminChatUnauthorized(res.message)
                        }
                        is com.example.admin.AdminResult.Failure -> {
                            _adminChatUiState.update { it.copy(isLoading = false, errorMessage = res.message) }
                        }
                    }
                }
            }
        }
    }

    fun setAdminChatTab(tab: com.example.chat.AdminChatTab) {
        _adminChatUiState.update {
            it.copy(activeTab = tab, selectedConversation = null, statusNotice = null, errorMessage = null)
        }
        refreshAdminChat()
    }

    fun setAdminChatFilter(filter: com.example.chat.AdminChatFilter) {
        _adminChatUiState.update { it.copy(filter = filter) }
        refreshAdminChatUnified(silent = false)
    }

    fun setAdminChatSearch(query: String) {
        _adminChatUiState.update { it.copy(searchQuery = query) }
        refreshAdminChat()
    }

    fun openAdminPrivateConversation(conv: com.example.chat.ChatPrivateConversation) {
        _adminChatUiState.update {
            it.copy(
                selectedConversation = conv,
                selectedConversationMessages = emptyList(),
                selectedConversationTypingUsers = emptyList(),
                replyingTo = null,
                editingMessage = null,
                pendingAttachment = null,
                statusNotice = null,
                errorMessage = null
            )
        }
        refreshAdminChatUnified(silent = false)
    }

    fun closeAdminPrivateConversation() {
        _adminChatUiState.update {
            it.copy(
                selectedConversation = null,
                selectedConversationMessages = emptyList(),
                selectedConversationTypingUsers = emptyList(),
                replyingTo = null,
                editingMessage = null,
                pendingAttachment = null
            )
        }
        refreshAdminChatUnified(silent = false)
    }

    fun adminSendPrivateReply(content: String) {
        val token = activeAdminTokenOrNotify() ?: return
        val cur = _adminChatUiState.value
        val convId = cur.selectedConversation?.id ?: return
        val replyToId = cur.replyingTo?.id
        val att = cur.pendingAttachment
        if (content.trim().isEmpty() && att == null) return
        viewModelScope.launch {
            _adminChatUiState.update {
                it.copy(isSubmitting = true, errorMessage = null, replyingTo = null, pendingAttachment = null)
            }
            when (
                val res = chatRepository.adminReplyPrivate(
                    adminToken = token,
                    conversationId = convId,
                    content = content,
                    replyToId = replyToId,
                    attachment = att
                )
            ) {
                is com.example.admin.AdminResult.Success -> {
                    _adminChatUiState.update { it.copy(isSubmitting = false) }
                    refreshAdminChatUnified(silent = true)
                }
                is com.example.admin.AdminResult.Unauthorized -> {
                    handleAdminChatUnauthorized(res.message)
                }
                is com.example.admin.AdminResult.Failure -> {
                    _adminChatUiState.update { it.copy(isSubmitting = false, errorMessage = res.message) }
                }
            }
        }
    }

    fun adminSendPublicAnnouncement(content: String, isAnnouncement: Boolean, isPinned: Boolean) {
        val token = activeAdminTokenOrNotify() ?: return
        val cur = _adminChatUiState.value
        val replyToId = cur.replyingTo?.id
        val att = cur.pendingAttachment
        if (content.trim().isEmpty() && att == null) return
        viewModelScope.launch {
            _adminChatUiState.update {
                it.copy(
                    isSubmitting = true,
                    errorMessage = null,
                    statusNotice = null,
                    replyingTo = null,
                    pendingAttachment = null
                )
            }
            when (
                val res = chatRepository.adminSendPublicAnnouncement(
                    adminToken = token,
                    content = content,
                    isAnnouncement = isAnnouncement,
                    isPinned = isPinned,
                    replyToId = replyToId,
                    attachment = att
                )
            ) {
                is com.example.admin.AdminResult.Success -> {
                    _adminChatUiState.update {
                        it.copy(isSubmitting = false, statusNotice = "Posted")
                    }
                    refreshAdminChatUnified(silent = true)
                }
                is com.example.admin.AdminResult.Unauthorized -> {
                    handleAdminChatUnauthorized(res.message)
                }
                is com.example.admin.AdminResult.Failure -> {
                    _adminChatUiState.update { it.copy(isSubmitting = false, errorMessage = res.message) }
                }
            }
        }
    }

    fun adminEditChatMessage(scope: String, messageId: String, newContent: String) {
        val token = activeAdminTokenOrNotify() ?: return
        viewModelScope.launch {
            when (val res = chatRepository.adminEditMessage(token, scope, messageId, newContent)) {
                is com.example.admin.AdminResult.Success -> {
                    refreshAdminChatUnified(silent = true)
                }
                is com.example.admin.AdminResult.Unauthorized -> {
                    handleAdminChatUnauthorized(res.message)
                }
                is com.example.admin.AdminResult.Failure -> {
                    _adminChatUiState.update { it.copy(errorMessage = res.message) }
                }
            }
        }
    }

    fun adminDeleteChatMessage(scope: String, messageId: String) {
        val token = activeAdminTokenOrNotify() ?: return
        viewModelScope.launch {
            when (val res = chatRepository.adminDeleteMessage(token, scope, messageId)) {
                is com.example.admin.AdminResult.Success -> {
                    _adminChatUiState.update { it.copy(statusNotice = "Deleted") }
                    refreshAdminChatUnified(silent = true)
                }
                is com.example.admin.AdminResult.Unauthorized -> {
                    handleAdminChatUnauthorized(res.message)
                }
                is com.example.admin.AdminResult.Failure -> {
                    _adminChatUiState.update { it.copy(errorMessage = res.message) }
                }
            }
        }
    }

    fun adminTogglePinChatMessage(scope: String, messageId: String, isPinned: Boolean) {
        val token = activeAdminTokenOrNotify() ?: return
        viewModelScope.launch {
            when (val res = chatRepository.adminTogglePinMessage(token, scope, messageId, isPinned)) {
                is com.example.admin.AdminResult.Success -> {
                    _adminChatUiState.update {
                        it.copy(statusNotice = if (isPinned) "Pinned" else "Unpinned")
                    }
                    refreshAdminChatUnified(silent = true)
                }
                is com.example.admin.AdminResult.Unauthorized -> {
                    handleAdminChatUnauthorized(res.message)
                }
                is com.example.admin.AdminResult.Failure -> {
                    _adminChatUiState.update { it.copy(errorMessage = res.message) }
                }
            }
        }
    }

    fun adminUpdatePrivateConversation(conversationId: String, isPinned: Boolean?, status: String?) {
        val token = activeAdminTokenOrNotify() ?: return
        viewModelScope.launch {
            when (val res = chatRepository.adminUpdateConversation(token, conversationId, isPinned, status)) {
                is com.example.admin.AdminResult.Success -> {
                    _adminChatUiState.update { cur ->
                        val updatedSelected = if (cur.selectedConversation?.id == conversationId) {
                            res.data
                        } else cur.selectedConversation
                        cur.copy(selectedConversation = updatedSelected)
                    }
                    refreshAdminChatUnified(silent = true)
                }
                is com.example.admin.AdminResult.Unauthorized -> {
                    handleAdminChatUnauthorized(res.message)
                }
                is com.example.admin.AdminResult.Failure -> {
                    _adminChatUiState.update { it.copy(errorMessage = res.message) }
                }
            }
        }
    }

    fun adminDeletePrivateConversation(conversationId: String) {
        val token = activeAdminTokenOrNotify() ?: return
        viewModelScope.launch {
            when (val res = chatRepository.adminDeleteConversation(token, conversationId)) {
                is com.example.admin.AdminResult.Success -> {
                    _adminChatUiState.update {
                        it.copy(
                            selectedConversation = if (it.selectedConversation?.id == conversationId) null else it.selectedConversation,
                            selectedConversationMessages = if (it.selectedConversation?.id == conversationId) emptyList() else it.selectedConversationMessages,
                            statusNotice = "Deleted"
                        )
                    }
                    refreshAdminChatUnified(silent = true)
                }
                is com.example.admin.AdminResult.Unauthorized -> {
                    handleAdminChatUnauthorized(res.message)
                }
                is com.example.admin.AdminResult.Failure -> {
                    _adminChatUiState.update { it.copy(errorMessage = res.message) }
                }
            }
        }
    }

    fun adminClearEligibleChats(scope: String) {
        val token = activeAdminTokenOrNotify() ?: return
        viewModelScope.launch {
            when (val res = chatRepository.adminClearEligibleChats(token, scope)) {
                is com.example.admin.AdminResult.Success -> {
                    _adminChatUiState.update { it.copy(statusNotice = "Cleared") }
                    refreshAdminChatUnified(silent = true)
                }
                is com.example.admin.AdminResult.Unauthorized -> {
                    handleAdminChatUnauthorized(res.message)
                }
                is com.example.admin.AdminResult.Failure -> {
                    _adminChatUiState.update { it.copy(errorMessage = res.message) }
                }
            }
        }
    }

    fun adminResolveChatReport(reportId: String, status: String, deleteMessage: Boolean, muteSender: Boolean) {
        val token = activeAdminTokenOrNotify() ?: return
        viewModelScope.launch {
            when (val res = chatRepository.adminResolveReport(token, reportId, status, deleteMessage, muteSender)) {
                is com.example.admin.AdminResult.Success -> {
                    _adminChatUiState.update { it.copy(statusNotice = "Updated") }
                    refreshAdminReports()
                    refreshAdminChatUnified(silent = true)
                }
                is com.example.admin.AdminResult.Unauthorized -> {
                    handleAdminChatUnauthorized(res.message)
                }
                is com.example.admin.AdminResult.Failure -> {
                    _adminChatUiState.update { it.copy(errorMessage = res.message) }
                }
            }
        }
    }

    override fun onCleared() {
        settingsAutoSaveCoordinator.flushPendingWrites()
        super.onCleared()
        supabaseAdminClient.clearSessionLocally()
        stopLocationIfIdle()
        calibrationMatchingScope.cancel()
    }
}
