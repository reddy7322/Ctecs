package com.example.ui

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import com.example.ui.theme.PencilArtSpacing
import com.example.ui.theme.PencilRulerFooter
import com.example.ui.theme.PencilRulerOrientation
import com.example.ui.theme.PencilScaleRuler
import com.example.ui.theme.PencilStrokeStyle
import com.example.ui.theme.pencilPaperBackground
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.semantics.clearAndSetSemantics
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AltRoute
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.GpsFixed
import androidx.compose.material.icons.rounded.GpsOff
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.FastOutLinearInEasing
import com.example.ui.tools.SmartHighwayToolsScreen
import com.example.ui.notes.SmartNotesScreen
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.camera.CameraScreen
import com.example.ui.home.HomeScreen
import com.example.ui.photos.PhotosScreen
import com.example.ui.routes.RoutesScreen
import com.example.ui.settings.SettingsDestination
import com.example.ui.settings.SettingsScreen
import com.example.guide.GuideScreenId
import com.example.ui.guide.BeginnerGuideHubScreen
import com.example.ui.guide.FirstLaunchWelcomeDialog
import com.example.ui.guide.GuideAnchorRegistry
import com.example.ui.guide.GuideCompletionBanner
import com.example.ui.guide.GuideSpotlightOverlay
import com.example.ui.guide.LocalGuideAnchorRegistry
import com.example.ui.guide.ScreenContextualHelpDialog
import com.example.ui.guide.WhatsNewGuideDialog
import com.example.ui.guide.guideAnchor
import com.example.ui.theme.DarkYellowSurface
import com.example.ui.theme.HighlightYellow
import com.example.ui.theme.PrimaryBackground
import com.example.ui.theme.PrimaryText
import com.example.ui.theme.SecondaryText
import com.example.ui.theme.SurfaceDark

@Composable
fun MainScreen(
    viewModel: MainViewModel,
    onExitApp: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val termsAcceptanceState by viewModel.termsAcceptanceState.collectAsStateWithLifecycle()
    val requiresTermsAcceptance = termsAcceptanceState.requiresAcceptance()

    // First-time launch gate (or material Terms version update): block main app until explicitly accepted.
    // Never requests Android permissions before acceptance; Exit App closes without entering Home.
    if (requiresTermsAcceptance) {
        com.example.ui.legal.FirstLaunchTermsGateScreen(
            acceptanceState = termsAcceptanceState,
            onAcceptAndContinue = { viewModel.acceptCurrentTerms() },
            onExitApp = {
                if (onExitApp != null) {
                    onExitApp()
                } else {
                    val activity = context as? android.app.Activity
                    activity?.finishAffinity() ?: activity?.finish()
                }
            },
            modifier = modifier
        )
        return
    }

    val currentTab by viewModel.currentTab.collectAsStateWithLifecycle()
    val guideUiState by viewModel.beginnerGuideController.uiState.collectAsStateWithLifecycle()
    val guideAnchorRegistry = remember { GuideAnchorRegistry() }
    val snackbarHostState = remember { SnackbarHostState() }
    val lifecycleOwner = LocalLifecycleOwner.current
    var pendingSettingsDestination by remember { mutableStateOf<SettingsDestination?>(null) }
    var returnToScreensaverFromSettings by remember { mutableStateOf(false) }
    var reopenScreensaverToken by remember { mutableStateOf(0) }

    fun hasAnyLocationPermission(): Boolean {
        val fine = androidx.core.content.ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val coarse = androidx.core.content.ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    var showLocationPermissionRationale by remember { mutableStateOf(false) }
    var locationRationaleDismissedThisSession by androidx.compose.runtime.saveable.rememberSaveable {
        mutableStateOf(false)
    }

    // Request ONLY location permissions when user explicitly approves the contextual rationale on a GPS-dependent feature
    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val fineGranted = permissions[Manifest.permission.ACCESS_FINE_LOCATION] == true
        val coarseGranted = permissions[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (fineGranted || coarseGranted) {
            viewModel.startLocation()
        }
    }

    LaunchedEffect(Unit) {
        viewModel.checkForFreshInstallRecoveryOnLaunch()
        // Do NOT request all Android permissions immediately on first launch.
        // Start location silently only if the user has already granted OS location permission.
        if (hasAnyLocationPermission()) {
            viewModel.startLocation()
        }
    }

    LaunchedEffect(currentTab) {
        viewModel.trackSafeTabNavigation(currentTab)
        val screenId = when (currentTab) {
            AppTab.HOME -> GuideScreenId.HOME
            AppTab.PROJECTS -> GuideScreenId.PROJECTS
            AppTab.ROUTES -> GuideScreenId.CALIBRATION
            AppTab.CAMERA -> GuideScreenId.CAMERA
            AppTab.PHOTOS -> GuideScreenId.PHOTOS
            AppTab.SURVEY -> GuideScreenId.SURVEY
            AppTab.SMART_NOTES -> GuideScreenId.NOTES
            AppTab.WEATHER -> GuideScreenId.WEATHER
            AppTab.HIGHWAY_TOOLS -> GuideScreenId.TOOLS
            AppTab.SETTINGS -> GuideScreenId.SETTINGS
        }
        viewModel.beginnerGuideController.onScreenVisited(screenId)

        // Explain & request location permission only when opening a GPS-dependent feature without permission
        val isGpsDependentTab = currentTab == AppTab.ROUTES ||
            currentTab == AppTab.SURVEY ||
            currentTab == AppTab.WEATHER
        if (isGpsDependentTab && !hasAnyLocationPermission() && !locationRationaleDismissedThisSession) {
            showLocationPermissionRationale = true
        }
        if (currentTab != AppTab.SETTINGS) {
            pendingSettingsDestination = null
            returnToScreensaverFromSettings = false
        }
    }

    LaunchedEffect(guideUiState.pendingNavigationScreen) {
        val target = guideUiState.pendingNavigationScreen ?: return@LaunchedEffect
        when (target) {
            GuideScreenId.HOME -> viewModel.setTab(AppTab.HOME)
            GuideScreenId.PROJECTS -> viewModel.openProjectManagement()
            GuideScreenId.CALIBRATION -> viewModel.openProjectManagement(
                projectId = viewModel.activeManagedProject.value?.id,
                section = com.example.model.ProjectDashboardSection.ROUTES
            )
            GuideScreenId.CAMERA -> viewModel.setTab(AppTab.CAMERA)
            GuideScreenId.PHOTOS -> viewModel.setTab(AppTab.PHOTOS)
            GuideScreenId.SURVEY -> viewModel.setTab(AppTab.SURVEY)
            GuideScreenId.NOTES -> viewModel.setTab(AppTab.SMART_NOTES)
            GuideScreenId.WEATHER -> viewModel.setTab(AppTab.WEATHER)
            GuideScreenId.TOOLS -> viewModel.setTab(AppTab.HIGHWAY_TOOLS)
            GuideScreenId.SETTINGS -> viewModel.setTab(AppTab.SETTINGS)
        }
        viewModel.beginnerGuideController.consumePendingNavigation()
    }

    var toolsBackStack by remember { mutableStateOf<List<String>>(emptyList()) }

    val pendingNotificationRequest by com.example.navigation.NotificationNavigationManager.pendingRequest.collectAsStateWithLifecycle()
    val notificationProjects by viewModel.managedProjects.collectAsStateWithLifecycle()
    val notificationAlarms by viewModel.chainageAlarmSettings.collectAsStateWithLifecycle()
    val activeSurveySession by viewModel.surveyManager.activeSession.collectAsStateWithLifecycle()

    LaunchedEffect(pendingNotificationRequest) {
        val req = pendingNotificationRequest ?: return@LaunchedEffect
        val validation = com.example.navigation.NotificationNavigationManager.validateRequest(
            request = req,
            existingProjectIds = notificationProjects.map { it.id }.toSet(),
            existingAlarmIds = notificationAlarms.alarms.map { it.id }.toSet(),
            activeSurveySessionId = activeSurveySession?.id
        )

        fun openDestination(dest: com.example.navigation.NotificationDestination, projectId: String?, alarmId: String?, filePath: String?) {
            when (dest) {
                com.example.navigation.NotificationDestination.CHAINAGE_ALARM -> {
                    toolsBackStack = listOf("chainage_alarm")
                    viewModel.setTab(AppTab.HIGHWAY_TOOLS)
                }
                com.example.navigation.NotificationDestination.TARGET_CHAINAGE_ALERT -> {
                    toolsBackStack = listOf("chainage_alarm")
                    viewModel.requestFocusChainageAlarm(alarmId)
                    viewModel.setTab(AppTab.HIGHWAY_TOOLS)
                }
                com.example.navigation.NotificationDestination.GPS_LOCATION_ALERT -> {
                    pendingSettingsDestination = SettingsDestination.GPS_COORDINATES
                    viewModel.setTab(AppTab.SETTINGS)
                }
                com.example.navigation.NotificationDestination.KM_STONE_ALERT -> {
                    pendingSettingsDestination = SettingsDestination.KM_STONE_ALERTS
                    viewModel.setTab(AppTab.SETTINGS)
                }
                com.example.navigation.NotificationDestination.SURVEY_ACTIVE -> {
                    viewModel.setTab(AppTab.SURVEY)
                }
                com.example.navigation.NotificationDestination.SURVEY_SAVED -> {
                    if (!projectId.isNullOrBlank()) {
                        viewModel.openProjectManagement(
                            projectId = projectId,
                            section = com.example.model.ProjectDashboardSection.SURVEY_DPR
                        )
                    } else {
                        viewModel.setTab(AppTab.SURVEY)
                    }
                }
                com.example.navigation.NotificationDestination.CAMERA -> {
                    viewModel.setTab(AppTab.CAMERA)
                }
                com.example.navigation.NotificationDestination.GALLERY -> {
                    viewModel.setTab(AppTab.PHOTOS)
                }
                com.example.navigation.NotificationDestination.NAVIGATION -> {
                    if (!projectId.isNullOrBlank()) {
                        viewModel.openProjectManagement(
                            projectId = projectId,
                            section = com.example.model.ProjectDashboardSection.ROUTES
                        )
                    } else {
                        viewModel.setTab(AppTab.ROUTES)
                    }
                }
                com.example.navigation.NotificationDestination.PROJECT_DETAILS -> {
                    if (!projectId.isNullOrBlank()) {
                        viewModel.openProjectManagement(
                            projectId = projectId,
                            section = com.example.model.ProjectDashboardSection.PROJECT_INFO
                        )
                    }
                }
                com.example.navigation.NotificationDestination.APP_UPDATE_AVAILABLE -> {
                    viewModel.setTab(AppTab.SETTINGS)
                    viewModel.openAvailableUpdateDialog()
                }
                com.example.navigation.NotificationDestination.DOWNLOAD_COMPLETE -> {
                    viewModel.setTab(AppTab.SETTINGS)
                    viewModel.openDownloadedUpdateInstaller(filePath)
                }
                com.example.navigation.NotificationDestination.UPDATE_SETTINGS -> {
                    viewModel.setTab(AppTab.SETTINGS)
                    viewModel.checkForAppUpdate(isManual = false, forceBypassCache = false)
                }
                com.example.navigation.NotificationDestination.VOICE_SYSTEM_ALERT -> {
                    pendingSettingsDestination = SettingsDestination.GLOBAL_VOICE
                    viewModel.setTab(AppTab.SETTINGS)
                }
                com.example.navigation.NotificationDestination.WEATHER_ALERT -> {
                    viewModel.setTab(AppTab.WEATHER)
                }
                com.example.navigation.NotificationDestination.BACKUP_RESTORE -> {
                    pendingSettingsDestination = SettingsDestination.BACKUP_RESTORE
                    viewModel.setTab(AppTab.SETTINGS)
                }
                com.example.navigation.NotificationDestination.GENERAL -> {
                    viewModel.setTab(AppTab.HOME)
                }
            }
        }

        when (validation) {
            is com.example.navigation.NotificationValidationResult.Valid -> {
                openDestination(
                    dest = validation.destination,
                    projectId = validation.projectId,
                    alarmId = validation.alarmId,
                    filePath = validation.filePath
                )
            }
            is com.example.navigation.NotificationValidationResult.Fallback -> {
                viewModel.showToast(validation.message, ToastType.WARNING)
                validation.fallbackDestination?.let { fallback ->
                    openDestination(fallback, null, null, null)
                }
            }
        }
        com.example.navigation.NotificationNavigationManager.consumePendingRequest(req.requestId)
    }

    // True lifecycle-aware GPS, sensor & local usage session management:
    // starts on ON_START and cleanly pauses hardware sensors, idle GPS & analytics session on ON_STOP.
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_START -> {
                    viewModel.onAppForegroundedForAnalytics()
                    if (hasAnyLocationPermission()) {
                        viewModel.startLocation()
                    }
                }
                androidx.lifecycle.Lifecycle.Event.ON_STOP -> {
                    viewModel.onAppBackgroundedForAnalytics()
                    viewModel.stopLocationIfIdle()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
            viewModel.onAppForegroundedForAnalytics()
            if (hasAnyLocationPermission()) {
                viewModel.startLocation()
            }
        }
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.onAppBackgroundedForAnalytics()
            viewModel.stopLocationIfIdle()
        }
    }

    // Collect UI messages and route them to top glass notification
    LaunchedEffect(Unit) {
        viewModel.uiMessages.collect { msg ->
            when (msg) {
                is UiMessage.Success -> viewModel.showToast("✓ ${msg.message}", ToastType.SUCCESS)
                is UiMessage.Error -> viewModel.showToast("✕ ${msg.message}", ToastType.ERROR)
                is UiMessage.Info -> viewModel.showToast(msg.message, ToastType.INFO)
            }
        }
    }

    var previousTabBeforeTools by remember { mutableStateOf<AppTab?>(null) }
    var previousTabBeforePhotos by remember { mutableStateOf<AppTab?>(null) }
    var previousTabBeforeQuickTarget by remember { mutableStateOf<AppTab?>(null) }
    var toolsSearchQuery by remember { mutableStateOf("") }
    var toolsSearchExpanded by remember { mutableStateOf(false) }
    val toolsScrollState = rememberScrollState()
    var showDocumentScanner by remember { mutableStateOf(false) }
    var showUsageStatistics by remember { mutableStateOf(false) }

    val mainCoroutineScope = rememberCoroutineScope()
    val toolsTransitionProgress = remember { Animatable(0f) }
    var shouldAnimateToolsFromHome by remember { mutableStateOf(false) }
    var snapNextToolsEntry by remember { mutableStateOf(false) }
    var isToolsSwipeGestureActive by remember { mutableStateOf(false) }
    var isClosingToolsToHome by remember { mutableStateOf(false) }

    LaunchedEffect(currentTab) {
        when (currentTab) {
            AppTab.HIGHWAY_TOOLS -> {
                isClosingToolsToHome = false
                if (snapNextToolsEntry || !shouldAnimateToolsFromHome) {
                    snapNextToolsEntry = false
                    toolsTransitionProgress.snapTo(1f)
                } else if (toolsTransitionProgress.value < 1f && !isToolsSwipeGestureActive) {
                    toolsTransitionProgress.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing)
                    )
                }
            }
            AppTab.HOME -> {
                snapNextToolsEntry = false
                if (!isClosingToolsToHome && !isToolsSwipeGestureActive && toolsTransitionProgress.value > 0f) {
                    toolsTransitionProgress.snapTo(0f)
                }
                shouldAnimateToolsFromHome = false
                isClosingToolsToHome = false
            }
            AppTab.SURVEY, AppTab.SMART_NOTES -> {
                isToolsSwipeGestureActive = false
                isClosingToolsToHome = false
                toolsTransitionProgress.snapTo(0f)
            }
            else -> {
                isToolsSwipeGestureActive = false
                isClosingToolsToHome = false
                shouldAnimateToolsFromHome = false
                snapNextToolsEntry = false
                toolsTransitionProgress.snapTo(0f)
            }
        }
    }

    val closeToolsWithBackNavigation: () -> Unit = {
        val target = previousTabBeforeTools ?: AppTab.HOME
        if (target == AppTab.HOME && shouldAnimateToolsFromHome) {
            if (!isClosingToolsToHome) {
                isClosingToolsToHome = true
                mainCoroutineScope.launch {
                    toolsTransitionProgress.animateTo(
                        targetValue = 0f,
                        animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing)
                    )
                    shouldAnimateToolsFromHome = false
                    previousTabBeforeTools = null
                    viewModel.setTab(AppTab.HOME)
                    isClosingToolsToHome = false
                }
            }
        } else {
            shouldAnimateToolsFromHome = false
            previousTabBeforeTools = null
            viewModel.setTab(target)
        }
    }

    // Single deterministic BackHandler so Tools always returns:
    // Selected Tool -> previous Tool / Tools root (preserving scroll/search) -> previous Tab / Home
    if (currentTab != AppTab.HOME && !showDocumentScanner && !showUsageStatistics) {
        BackHandler {
            when {
                currentTab == AppTab.HIGHWAY_TOOLS && toolsBackStack.isNotEmpty() -> {
                    val closingTop = toolsBackStack.last()
                    toolsBackStack = toolsBackStack.dropLast(1)
                    if (closingTop == "kmz_kml_converter") {
                        val pending = viewModel.pendingConverterHandoff.value
                        viewModel.consumePendingConverterHandoff()
                        viewModel.cleanupConverterHandoffFile(pending?.file)
                    }
                }
                currentTab == AppTab.HIGHWAY_TOOLS && toolsSearchExpanded -> {
                    toolsSearchExpanded = false
                    toolsSearchQuery = ""
                }
                currentTab == AppTab.HIGHWAY_TOOLS -> closeToolsWithBackNavigation()
                (currentTab == AppTab.SURVEY || currentTab == AppTab.SMART_NOTES) &&
                    previousTabBeforeQuickTarget == AppTab.HIGHWAY_TOOLS -> {
                    previousTabBeforeQuickTarget = null
                    snapNextToolsEntry = true
                    viewModel.setTab(AppTab.HIGHWAY_TOOLS)
                }
                currentTab == AppTab.PHOTOS && previousTabBeforePhotos != null -> {
                    val backTarget = previousTabBeforePhotos ?: AppTab.HOME
                    previousTabBeforePhotos = null
                    viewModel.setTab(backTarget)
                }
                else -> {
                    previousTabBeforePhotos = null
                    previousTabBeforeQuickTarget = null
                    viewModel.setTab(AppTab.HOME)
                }
            }
        }
    }

    androidx.compose.runtime.CompositionLocalProvider(
        LocalGuideAnchorRegistry provides guideAnchorRegistry
    ) {
    Scaffold(
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
        containerColor = if (com.example.ui.theme.CtecsTheme.colors.isPencilArt) Color.Transparent else MaterialTheme.colorScheme.background,
        modifier = modifier.then(
            if (showUsageStatistics) {
                Modifier
                    .graphicsLayer { alpha = 0f }
                    .clearAndSetSemantics {}
            } else {
                Modifier
            }
        ),
        bottomBar = {
            if (!showDocumentScanner && !showUsageStatistics && currentTab != AppTab.CAMERA && currentTab != AppTab.SURVEY && currentTab != AppTab.WEATHER) {
                val c = com.example.ui.theme.CtecsTheme.colors
                val isPencilArt = c.isPencilArt
                val selectedPillBg = if (isPencilArt) Color.Transparent else c.accent.copy(alpha = if (c.isDark) 0.16f else 0.12f)
                val selectedIconColor = if (isPencilArt) c.textPrimary else c.accent
                val unselectedIconColor = c.textMuted

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (isPencilArt) {
                                Modifier.background(c.surface)
                            } else {
                                Modifier.background(
                                    androidx.compose.ui.graphics.Brush.verticalGradient(
                                        0.0f to Color.Transparent,
                                        0.24f to c.background.copy(alpha = if (c.isDark) 0.88f else 0.94f),
                                        1.0f to c.background
                                    )
                                )
                            }
                        )
                        .windowInsetsPadding(androidx.compose.foundation.layout.WindowInsets.navigationBars)
                        .guideAnchor("main_bottom_nav")
                ) {
                    if (isPencilArt) {
                        PencilRulerFooter(
                            tickStep = 12.dp
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceAround,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val galleryAddedPulse by viewModel.galleryPhotoAddedPulse.collectAsStateWithLifecycle()
                        val navCameraSettings by viewModel.cameraSettings.collectAsStateWithLifecycle()
                        val galleryNavIconPulseScale = com.example.ui.camera.rememberGalleryIconPulseScale(
                            pulseToken = galleryAddedPulse,
                            enabled = navCameraSettings.galleryIconAnimationEnabled,
                            animationStyle = navCameraSettings.captureAnimationStyle
                        )

                        val tabs = listOf(
                            Triple(AppTab.HOME, if (isPencilArt) com.example.ui.theme.PencilArtIcons.Home else Icons.Default.Home, "Home"),
                            Triple(AppTab.CAMERA, if (isPencilArt) com.example.ui.theme.PencilArtIcons.Camera else Icons.Default.CameraAlt, "Camera"),
                            Triple(AppTab.PHOTOS, if (isPencilArt) com.example.ui.theme.PencilArtIcons.Gallery else Icons.Default.PhotoLibrary, "Gallery"),
                            Triple(AppTab.SETTINGS, if (isPencilArt) com.example.ui.theme.PencilArtIcons.Settings else Icons.Default.Settings, "Settings")
                        )

                        tabs.forEach { (tab, icon, label) ->
                            val isSelected = currentTab == tab
                            val iconTint by animateColorAsState(
                                targetValue = if (isSelected) selectedIconColor else unselectedIconColor,
                                animationSpec = tween(200),
                                label = "icon_tint"
                            )
                            val bgTintState = animateColorAsState(
                                targetValue = if (isSelected) selectedPillBg else Color.Transparent,
                                animationSpec = tween(200),
                                label = "icon_bg"
                            )
                            val pillWidth by animateDpAsState(
                                targetValue = if (isSelected) 44.dp else 38.dp,
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                    stiffness = Spring.StiffnessMedium
                                ),
                                label = "nav_pill_width"
                            )
                            val itemScale = if (tab == AppTab.PHOTOS) galleryNavIconPulseScale else 1f

                            Column(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(if (isPencilArt) 6.dp else 12.dp))
                                    .clickable {
                                        previousTabBeforePhotos = null
                                        previousTabBeforeQuickTarget = null
                                        if (tab == AppTab.HOME && currentTab == AppTab.HIGHWAY_TOOLS && shouldAnimateToolsFromHome) {
                                            closeToolsWithBackNavigation()
                                        } else {
                                            if (tab == AppTab.HIGHWAY_TOOLS && currentTab != AppTab.HIGHWAY_TOOLS) {
                                                previousTabBeforeTools = currentTab
                                                shouldAnimateToolsFromHome = currentTab == AppTab.HOME
                                            }
                                            viewModel.setTab(tab)
                                        }
                                    }
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                    .testTag("nav_item_${tab.name.lowercase()}"),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(1.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .height(26.dp)
                                        .width(pillWidth)
                                        .graphicsLayer {
                                            scaleX = itemScale
                                            scaleY = itemScale
                                        }
                                        .clip(RoundedCornerShape(if (isPencilArt) 4.dp else 13.dp))
                                        .drawBehind {
                                            drawRect(color = bgTintState.value)
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = label,
                                        tint = if (isPencilArt && isSelected) c.accent else iconTint,
                                        modifier = Modifier.size(if (isPencilArt) 20.dp else 19.dp)
                                    )
                                }
                                Text(
                                    text = label,
                                    color = iconTint,
                                    fontSize = 10.sp,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                    maxLines = 1
                                )
                                // Hand-drawn orange selected-state underline in Pencil Art mode
                                if (isPencilArt) {
                                    val underlineAlpha by animateFloatAsState(
                                        targetValue = if (isSelected) 1f else 0f,
                                        animationSpec = tween(220),
                                        label = "pencil_nav_underline"
                                    )
                                    Box(
                                        modifier = Modifier
                                            .width(if (isSelected) 24.dp else 8.dp)
                                            .height(2.dp)
                                            .graphicsLayer { alpha = underlineAlpha }
                                            .background(c.accent, RoundedCornerShape(1.dp))
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (com.example.ui.theme.isAppPencilArtTheme()) {
                        Modifier.pencilPaperBackground()
                    } else {
                        Modifier
                    }
                )
                .padding(innerPadding)
        ) {
            val isToolsOverlayVisible by remember(currentTab) {
                derivedStateOf {
                    currentTab == AppTab.HIGHWAY_TOOLS || toolsTransitionProgress.value > 0.001f
                }
            }
            val shouldKeepHomeMounted = currentTab == AppTab.HOME ||
                (isToolsOverlayVisible && previousTabBeforeTools == AppTab.HOME && shouldAnimateToolsFromHome)
            val isHomeObscuredByTools by remember(currentTab) {
                derivedStateOf {
                    currentTab == AppTab.HIGHWAY_TOOLS && toolsTransitionProgress.value >= 0.99f && !isClosingToolsToHome
                }
            }

            if (shouldKeepHomeMounted) {
                HomeScreen(
                    viewModel = viewModel,
                    onNavigateToCamera = { viewModel.setTab(AppTab.CAMERA) },
                    onNavigateToPhotos = { viewModel.setTab(AppTab.PHOTOS) },
                    onNavigateToRoutes = {
                        viewModel.openProjectManagement(
                            projectId = viewModel.activeManagedProject.value?.id,
                            section = com.example.model.ProjectDashboardSection.ROUTES
                        )
                    },
                    onNavigateToProjects = { viewModel.openProjectManagement() },
                    onNavigateToSettings = { viewModel.setTab(AppTab.SETTINGS) },
                    onNavigateToTools = {
                        if (currentTab != AppTab.HIGHWAY_TOOLS && !isClosingToolsToHome) {
                            previousTabBeforeTools = AppTab.HOME
                            shouldAnimateToolsFromHome = true
                            snapNextToolsEntry = false
                            viewModel.setTab(AppTab.HIGHWAY_TOOLS)
                        }
                    },
                    onNavigateToNotes = {
                        previousTabBeforeQuickTarget = AppTab.HOME
                        viewModel.setTab(AppTab.SMART_NOTES)
                    },
                    onNavigateToSurvey = {
                        previousTabBeforeQuickTarget = AppTab.HOME
                        viewModel.setTab(AppTab.SURVEY)
                    },
                    onNavigateToWeather = { viewModel.setTab(AppTab.WEATHER) },
                    onSwipeUpToolsProgress = { progress ->
                        if (currentTab == AppTab.HOME && !isClosingToolsToHome) {
                            isToolsSwipeGestureActive = true
                            shouldAnimateToolsFromHome = true
                            snapNextToolsEntry = false
                            previousTabBeforeTools = AppTab.HOME
                            mainCoroutineScope.launch {
                                toolsTransitionProgress.snapTo(progress.coerceIn(0f, 1f))
                            }
                        }
                    },
                    onSwipeUpToolsEnd = { _, shouldCommit ->
                        if (currentTab == AppTab.HOME && isToolsSwipeGestureActive && !isClosingToolsToHome) {
                            isToolsSwipeGestureActive = false
                            if (shouldCommit) {
                                previousTabBeforeTools = AppTab.HOME
                                shouldAnimateToolsFromHome = true
                                snapNextToolsEntry = false
                                viewModel.setTab(AppTab.HIGHWAY_TOOLS)
                                mainCoroutineScope.launch {
                                    toolsTransitionProgress.animateTo(
                                        targetValue = 1f,
                                        animationSpec = tween(durationMillis = 260, easing = FastOutSlowInEasing)
                                    )
                                }
                            } else {
                                mainCoroutineScope.launch {
                                    toolsTransitionProgress.animateTo(
                                        targetValue = 0f,
                                        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
                                    )
                                    shouldAnimateToolsFromHome = false
                                }
                            }
                        } else {
                            isToolsSwipeGestureActive = false
                        }
                    },
                    onSwipeUpToolsCancel = {
                        isToolsSwipeGestureActive = false
                        if (currentTab == AppTab.HOME && !isClosingToolsToHome) {
                            mainCoroutineScope.launch {
                                toolsTransitionProgress.animateTo(
                                    targetValue = 0f,
                                    animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)
                                )
                                shouldAnimateToolsFromHome = false
                            }
                        }
                    },
                    onOpenScreensaverSettings = {
                        pendingSettingsDestination = SettingsDestination.SCREENSAVER
                        returnToScreensaverFromSettings = true
                        viewModel.setTab(AppTab.SETTINGS)
                    },
                    reopenScreensaverToken = reopenScreensaverToken,
                    onReopenScreensaverConsumed = { reopenScreensaverToken = 0 },
                    modifier = if (isHomeObscuredByTools) {
                        Modifier.clearAndSetSemantics {}
                    } else {
                        Modifier
                    }
                )
            }

            when (currentTab) {
                AppTab.HOME, AppTab.HIGHWAY_TOOLS -> Unit
                AppTab.CAMERA -> if (showDocumentScanner) {
                    com.example.ui.scanner.DocumentScannerScreen(
                        onClose = { showDocumentScanner = false }
                    )
                } else {
                    CameraScreen(
                        viewModel = viewModel,
                        onNavigateToHome = { viewModel.setTab(AppTab.HOME) },
                        onNavigateToPhotos = {
                            previousTabBeforePhotos = AppTab.CAMERA
                            viewModel.setTab(AppTab.PHOTOS)
                        },
                        onNavigateToRoutes = {
                            viewModel.openProjectManagement(
                                projectId = viewModel.activeManagedProject.value?.id,
                                section = com.example.model.ProjectDashboardSection.ROUTES
                            )
                        },
                        onNavigateToSettings = { viewModel.setTab(AppTab.SETTINGS) },
                        onOpenDocumentScanner = { showDocumentScanner = true }
                    )
                }
                AppTab.PHOTOS -> PhotosScreen(
                    viewModel = viewModel,
                    onNavigateBack = {
                        val backTarget = previousTabBeforePhotos ?: AppTab.HOME
                        previousTabBeforePhotos = null
                        viewModel.setTab(backTarget)
                    }
                )
                AppTab.PROJECTS -> com.example.ui.projects.ProjectsHubScreen(
                    viewModel = viewModel,
                    onNavigateBack = { viewModel.setTab(AppTab.HOME) },
                    onNavigateToSurvey = { viewModel.setTab(AppTab.SURVEY) },
                    onNavigateToNotes = { viewModel.setTab(AppTab.SMART_NOTES) },
                    onNavigateToPhotos = { viewModel.setTab(AppTab.PHOTOS) }
                )
                AppTab.ROUTES -> com.example.ui.projects.ProjectsHubScreen(
                    viewModel = viewModel,
                    onNavigateBack = { viewModel.setTab(AppTab.HOME) },
                    onNavigateToSurvey = { viewModel.setTab(AppTab.SURVEY) },
                    onNavigateToNotes = { viewModel.setTab(AppTab.SMART_NOTES) },
                    onNavigateToPhotos = { viewModel.setTab(AppTab.PHOTOS) }
                )
                AppTab.SMART_NOTES -> SmartNotesScreen(
                    viewModel = viewModel,
                    onNavigateBack = {
                        val target = previousTabBeforeQuickTarget ?: AppTab.HOME
                        previousTabBeforeQuickTarget = null
                        if (target == AppTab.HIGHWAY_TOOLS) {
                            snapNextToolsEntry = true
                        }
                        viewModel.setTab(target)
                    }
                )
                AppTab.SURVEY -> com.example.ui.survey.SurveyScreen(
                    viewModel = viewModel,
                    onNavigateBack = {
                        val target = previousTabBeforeQuickTarget ?: AppTab.HOME
                        previousTabBeforeQuickTarget = null
                        if (target == AppTab.HIGHWAY_TOOLS) {
                            snapNextToolsEntry = true
                        }
                        viewModel.setTab(target)
                    }
                )
                AppTab.WEATHER -> {
                    val weatherUiState by viewModel.weatherUiState.collectAsStateWithLifecycle()
                    val forecastBundle by viewModel.weatherForecastBundle.collectAsStateWithLifecycle()
                    val locName by viewModel.currentLocationName.collectAsStateWithLifecycle()
                    val camSettings by viewModel.cameraSettings.collectAsStateWithLifecycle()
                    val weatherIntelSettings by viewModel.weatherIntelligenceSettings.collectAsStateWithLifecycle()
                    val assessments by viewModel.highwayWorkAssessments.collectAsStateWithLifecycle()
                    val selectedActivity by viewModel.selectedWeatherWorkActivity.collectAsStateWithLifecycle()
                    val hourlyTimeline by viewModel.hourlyWorkSuitabilityTimeline.collectAsStateWithLifecycle()
                    val siteMeasurements by viewModel.actualSiteMeasurements.collectAsStateWithLifecycle()
                    val delayRiskSummary by viewModel.weatherDelayRiskSummary.collectAsStateWithLifecycle()
                    val actionableAlerts by viewModel.actionableWeatherAlerts.collectAsStateWithLifecycle()
                    val liveMatch by viewModel.liveMatchResult.collectAsStateWithLifecycle()
                    val locState by viewModel.locationState.collectAsStateWithLifecycle()
                    val projProfile by viewModel.projectProfile.collectAsStateWithLifecycle()
                    val activeRoute by viewModel.activeRouteData.collectAsStateWithLifecycle()
                    val activeManagedProj by viewModel.activeManagedProject.collectAsStateWithLifecycle()
                    val weatherExpandedSections by viewModel.weatherExpandedSections.collectAsStateWithLifecycle()
                    val effectiveMiniMapLayer by viewModel.effectiveMiniMapLayer.collectAsStateWithLifecycle()
                    val weatherHomeMiniMapState by viewModel.homeScreensaverSettings.collectAsStateWithLifecycle()

                    var lastValidHighwaySnapshot by remember {
                        mutableStateOf<com.example.ui.weather.LiveHighwayLocationSnapshot?>(null)
                    }
                    val liveHighwayLocation = remember(
                        liveMatch,
                        locState,
                        projProfile,
                        activeRoute,
                        locName,
                        lastValidHighwaySnapshot
                    ) {
                        com.example.ui.weather.buildLiveHighwayLocationSnapshot(
                            matchResult = liveMatch,
                            locationState = locState,
                            projectProfile = projProfile,
                            activeRoute = activeRoute,
                            resolvedLocationName = locName,
                            lastKnownValid = lastValidHighwaySnapshot
                        )
                    }
                    LaunchedEffect(
                        liveHighwayLocation.currentChainageText,
                        liveHighwayLocation.isChainageStale,
                        liveHighwayLocation.sideOfRoad,
                        liveHighwayLocation.roadOrProjectName
                    ) {
                        if (liveHighwayLocation.currentChainageText.isNotBlank() && !liveHighwayLocation.isChainageStale) {
                            lastValidHighwaySnapshot = liveHighwayLocation
                        }
                    }

                    com.example.ui.weather.WeatherDashboardScreen(
                        weatherUiState = weatherUiState,
                        forecastBundle = forecastBundle,
                        resolvedLocationName = locName,
                        is24HourFormat = camSettings.is24HourFormat,
                        settings = weatherIntelSettings,
                        assessments = assessments,
                        selectedActivity = selectedActivity,
                        hourlyWorkTimeline = hourlyTimeline,
                        siteMeasurements = siteMeasurements,
                        delayRiskSummary = delayRiskSummary,
                        actionableAlerts = actionableAlerts,
                        onSelectActivity = { viewModel.selectWeatherWorkActivity(it) },
                        onUpdateContractSpec = { viewModel.updateContractSpecificationConfig(it) },
                        onUpdateSiteMeasurements = { viewModel.updateActualSiteMeasurements(it) },
                        onRefreshWeather = { viewModel.refreshWeather(force = true) },
                        onNavigateBack = { viewModel.setTab(AppTab.HOME) },
                        liveHighwayLocation = liveHighwayLocation,
                        expandedSections = weatherExpandedSections,
                        onToggleSection = { viewModel.toggleWeatherSection(it) },
                        onUpdateWeatherSettings = { viewModel.updateWeatherIntelligenceSettings(it) },
                        activeRoute = activeRoute,
                        vehicleBearingDegrees = locState.bearing,
                        projectMorthProfile = activeManagedProj?.morthSpecProfile
                            ?: com.example.morth.ProjectMorthSpecProfile(),
                        activeProjectName = activeManagedProj?.name.orEmpty(),
                        activeProjectId = activeManagedProj?.let { it.projectCode.ifBlank { it.id } }.orEmpty(),
                        onConfirmSixthRevision = activeManagedProj?.let { proj ->
                            { viewModel.confirmProjectSixthRevisionAdoption(proj.id) }
                        },
                        onOpenHelp = { viewModel.beginnerGuideController.openContextualHelp(GuideScreenId.WEATHER) },
                        miniMapLayer = effectiveMiniMapLayer,
                        onToggleMiniMapLayer = { viewModel.setMiniMapLayerForActiveProject(it) },
                        miniMapOrientationMode = weatherHomeMiniMapState.miniMapOrientation,
                        onToggleMiniMapOrientation = { viewModel.toggleMiniMapOrientationMode() }
                    )
                }
                AppTab.SETTINGS -> SettingsScreen(
                    viewModel = viewModel,
                    onNavigateBack = {
                        val shouldReopenScreensaver = returnToScreensaverFromSettings
                        returnToScreensaverFromSettings = false
                        pendingSettingsDestination = null
                        if (shouldReopenScreensaver) {
                            reopenScreensaverToken += 1
                        }
                        viewModel.setTab(AppTab.HOME)
                    },
                    onOpenBeginnerGuide = {
                        viewModel.recordUsageFeatureVisited(com.example.analytics.CtecsFeatureModule.BEGINNER_GUIDE)
                        viewModel.beginnerGuideController.openGuideHub()
                    },
                    onOpenUsageStatistics = { showUsageStatistics = true },
                    onOpenHelp = { viewModel.beginnerGuideController.openContextualHelp(GuideScreenId.SETTINGS) },
                    initialDestination = pendingSettingsDestination,
                    directReturnOnBack = returnToScreensaverFromSettings,
                    onInitialDestinationConsumed = { pendingSettingsDestination = null }
                )
            }

            if (isToolsOverlayVisible) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val p = toolsTransitionProgress.value.coerceIn(0f, 1f)
                            translationY = (1f - p) * size.height
                            if (p in 0.001f..0.995f) {
                                val cornerPx = (24.dp.toPx() * (1f - p)).coerceAtLeast(0f)
                                shape = RoundedCornerShape(topStart = cornerPx, topEnd = cornerPx)
                                clip = true
                                shadowElevation = 18.dp.toPx() * p
                            } else {
                                clip = false
                                shadowElevation = 0f
                            }
                        }
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Main)
                                    event.changes.forEach { change ->
                                        if (change.changedToDownIgnoreConsumed() && !change.isConsumed) {
                                            change.consume()
                                        }
                                    }
                                }
                            }
                        }
                        .testTag("tools_transition_overlay")
                ) {
                    SmartHighwayToolsScreen(
                        viewModel = viewModel,
                        onNavigateBack = closeToolsWithBackNavigation,
                        onOpenHelp = { viewModel.beginnerGuideController.openContextualHelp(GuideScreenId.TOOLS) },
                        onNavigateToSurvey = {
                            previousTabBeforeQuickTarget = AppTab.HIGHWAY_TOOLS
                            viewModel.setTab(AppTab.SURVEY)
                        },
                        onNavigateToNotes = {
                            previousTabBeforeQuickTarget = AppTab.HIGHWAY_TOOLS
                            viewModel.setTab(AppTab.SMART_NOTES)
                        },
                        externalToolBackStack = toolsBackStack,
                        onExternalToolBackStackChange = { toolsBackStack = it },
                        externalSearchQuery = toolsSearchQuery,
                        onExternalSearchQueryChange = { toolsSearchQuery = it },
                        externalSearchExpanded = toolsSearchExpanded,
                        onExternalSearchExpandedChange = { toolsSearchExpanded = it },
                        toolsListScrollState = toolsScrollState
                    )
                }
            }
        }
    }

    // Top In-App Minimalist Glass Status Pill (never overlaps the pull-to-refresh pill)
    val toastMessage by viewModel.toastMessage.collectAsStateWithLifecycle()
    val homeGlobalRefreshState by viewModel.homeGlobalRefreshState.collectAsStateWithLifecycle()
    val visibleToast = if (homeGlobalRefreshState.phase != com.example.model.HomeGlobalRefreshPhase.IDLE) {
        null
    } else {
        toastMessage
    }
    AnimatedGlassToast(
        toastMessage = visibleToast,
        onDismiss = { viewModel.clearToast() }
    )

    // App Update Dialog
    val availableUpdate by viewModel.availableUpdate.collectAsStateWithLifecycle()
    val isDownloadingUpdate by viewModel.isDownloadingUpdate.collectAsStateWithLifecycle()
    val updateDownloadProgress by viewModel.updateDownloadProgress.collectAsStateWithLifecycle()

    availableUpdate?.let { updateInfo ->
        com.example.ui.update.UpdateAvailableDialog(
            releaseInfo = updateInfo,
            isDownloading = isDownloadingUpdate,
            downloadProgress = updateDownloadProgress,
            onDownloadAndInstall = { viewModel.downloadAndInstallUpdate() },
            onDismiss = { viewModel.dismissUpdateDialog() }
        )
    }

    // Dynamic What's New Dialog
    val showWhatsNewDialog by viewModel.showWhatsNewDialog.collectAsStateWithLifecycle()
    val whatsNewFeatures by viewModel.whatsNewFeatures.collectAsStateWithLifecycle()
    val currentWhatsNewEntry by viewModel.currentWhatsNewEntry.collectAsStateWithLifecycle()
    val isLoadingReleaseNotes by viewModel.isLoadingReleaseNotes.collectAsStateWithLifecycle()
    val releaseNotesError by viewModel.releaseNotesError.collectAsStateWithLifecycle()
    val changelogSourceStatus by viewModel.changelogSourceStatus.collectAsStateWithLifecycle()

    if (showWhatsNewDialog) {
        com.example.ui.update.WhatsNewDialog(
            versionName = com.example.BuildConfig.VERSION_NAME,
            features = whatsNewFeatures,
            releaseEntry = currentWhatsNewEntry,
            isLoading = isLoadingReleaseNotes,
            unavailableMessage = releaseNotesError,
            sourceStatus = changelogSourceStatus,
            onRefresh = { viewModel.refreshReleaseNotes(forceRefresh = true) },
            onDismiss = { viewModel.dismissWhatsNew() }
        )
    }

    // Launch-time Interrupted Survey Resume Dialog
    val interruptedSession by viewModel.interruptedSurveySession.collectAsStateWithLifecycle()
    interruptedSession?.let { session ->
        com.example.ui.survey.ResumeSessionDialog(
            session = session,
            onResume = { viewModel.resumeInterruptedSurvey(session) },
            onDiscard = { viewModel.discardInterruptedSurvey(session) },
            onDismiss = { viewModel.dismissInterruptedSurveyPrompt() }
        )
    }

    // Active KML/KMZ Import Progress Dialog with instant Cancel
    val routeImportProgress by viewModel.routeImportProgress.collectAsStateWithLifecycle()
    routeImportProgress?.let { progress ->
        RouteImportProgressDialog(
            progress = progress,
            onCancel = { viewModel.cancelActiveRouteImport() }
        )
    }

    // Compact Unsupported Heavy/Complex KML/KMZ Notification & Converter Redirect Dialog
    val unsupportedImportPrompt by viewModel.unsupportedImportPrompt.collectAsStateWithLifecycle()
    unsupportedImportPrompt?.let { prompt ->
        UnsupportedKmlFileDialog(
            fileName = prompt.fileName,
            onConvertFile = { viewModel.acceptConvertUnsupportedFile() },
            onCancel = { viewModel.dismissUnsupportedImportPrompt() }
        )
    }

    // System-wide External KMZ/KML Open With / Share confirmation dialog
    val externalImportState by viewModel.externalImportState.collectAsStateWithLifecycle()
    val externalImportProjects by viewModel.managedProjects.collectAsStateWithLifecycle()
    externalImportState?.let { importState ->
        com.example.ui.dialogs.ExternalKmzImportDialog(
            state = importState,
            existingProjects = externalImportProjects,
            onCreateNewProjectClick = { viewModel.openExternalImportCreateProject() },
            onAddToExistingClick = { viewModel.openExternalImportSelectProject() },
            onConfirmCreateProject = { name -> viewModel.importExternalFilesIntoNewProject(name) },
            onSelectExistingProject = { id -> viewModel.importExternalFilesIntoExistingProject(id) },
            onBack = { viewModel.backToExternalImportChoice() },
            onDismiss = { viewModel.dismissExternalImport() }
        )
    }

    // Automatic Post-Reinstall Local Backup Recovery Dialog
    val freshInstallOffer by viewModel.freshInstallRecoveryOffer.collectAsStateWithLifecycle()
    val unifiedBackupProgress by viewModel.unifiedBackupProgress.collectAsStateWithLifecycle()
    val recoveryContext = androidx.compose.ui.platform.LocalContext.current
    freshInstallOffer?.let { offer ->
        com.example.ui.backup.FreshInstallRecoveryDialog(
            offer = offer,
            progress = unifiedBackupProgress,
            onRestore = { snap, sel, pwd ->
                viewModel.restoreFromFreshInstallOffer(snap, sel, pwd)
            },
            onStartFresh = { viewModel.dismissFreshInstallRecovery() }
        )
    }

    // Minimalist Transparent CTECS Startup Loader (appears only once during app startup)
    val startupLoaderState by viewModel.startupLoaderState.collectAsStateWithLifecycle()

    // Once-daily WhatsApp Community Startup Invitation (never during camera/video/critical operations)
    val isRecordingVideo by viewModel.isRecording.collectAsStateWithLifecycle()
    val isCapturingPhoto by viewModel.isCapturing.collectAsStateWithLifecycle()
    val whatsAppInviteManager = remember(recoveryContext) {
        com.example.community.WhatsAppCommunityInvitationManager(recoveryContext)
    }
    var whatsAppStartupEvaluated by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var showWhatsAppInvitePopup by remember { mutableStateOf(false) }

    val isCriticalOrCaptureActive = isRecordingVideo ||
        isCapturingPhoto ||
        currentTab == AppTab.CAMERA ||
        currentTab == AppTab.SURVEY ||
        showDocumentScanner ||
        startupLoaderState.isVisible ||
        availableUpdate != null ||
        showWhatsNewDialog ||
        interruptedSession != null ||
        routeImportProgress != null ||
        unsupportedImportPrompt != null ||
        externalImportState != null ||
        freshInstallOffer != null

    LaunchedEffect(isCriticalOrCaptureActive, whatsAppStartupEvaluated) {
        if (isCriticalOrCaptureActive) {
            if (showWhatsAppInvitePopup) {
                showWhatsAppInvitePopup = false
            }
            return@LaunchedEffect
        }
        if (!whatsAppStartupEvaluated) {
            whatsAppStartupEvaluated = true
            if (whatsAppInviteManager.shouldShowToday()) {
                whatsAppInviteManager.markShownToday()
                showWhatsAppInvitePopup = true
            }
        }
    }

    if (showWhatsAppInvitePopup) {
        com.example.ui.community.WhatsAppCommunityPopup(
            onJoinGroup = {
                showWhatsAppInvitePopup = false
                com.example.community.WhatsAppCommunityInvitationManager.openWhatsAppGroupInvite(recoveryContext)
            },
            onDismiss = { showWhatsAppInvitePopup = false }
        )
    }

    LaunchedEffect(startupLoaderState.isVisible) {
        if (!startupLoaderState.isVisible) {
            viewModel.beginnerGuideController.evaluateOnStartup()
        }
    }

    // Dynamic Beginner Guide Hub (7 categories, replay/reset, preferences)
    if (guideUiState.showGuideHub) {
        BackHandler {
            viewModel.beginnerGuideController.closeGuideHub()
        }
        BeginnerGuideHubScreen(
            uiState = guideUiState,
            categoryCompletion = { cat -> viewModel.beginnerGuideController.categoryCompletion(cat) },
            onStartCategory = { cat, replay -> viewModel.beginnerGuideController.startCategoryWalkthrough(cat, replay) },
            onRestartAll = { viewModel.beginnerGuideController.restartAllTutorials() },
            onResetProgress = { viewModel.beginnerGuideController.resetTutorialProgress() },
            onToggleAutoHints = { viewModel.beginnerGuideController.setAutoHintsEnabled(it) },
            onToggleUpdateIntro = { viewModel.beginnerGuideController.setUpdateIntroEnabled(it) },
            onCheckUpdates = { viewModel.beginnerGuideController.checkForRemoteGuideUpdates() },
            onClose = { viewModel.beginnerGuideController.closeGuideHub() }
        )
    }

    // Contextual "?" Screen Help Dialog
    val contextualHelpScreen = guideUiState.contextualHelpScreen
    if (contextualHelpScreen != null && !isRecordingVideo && !isCapturingPhoto) {
        ScreenContextualHelpDialog(
            screenId = contextualHelpScreen,
            steps = viewModel.beginnerGuideController.stepsForScreen(contextualHelpScreen),
            onStartScreenWalkthrough = { viewModel.beginnerGuideController.startScreenWalkthrough(contextualHelpScreen) },
            onOpenFullGuide = { viewModel.beginnerGuideController.openGuideHub() },
            onDismiss = { viewModel.beginnerGuideController.closeContextualHelp() }
        )
    }

    // First-Launch Compact Welcome Introduction
    if (
        guideUiState.showWelcomePrompt &&
        !isCriticalOrCaptureActive &&
        !showWhatsAppInvitePopup &&
        !guideUiState.showGuideHub &&
        guideUiState.activeWalkthrough == null
    ) {
        FirstLaunchWelcomeDialog(
            onStartGuide = { viewModel.beginnerGuideController.startGuideFromWelcome() },
            onSkip = { viewModel.beginnerGuideController.skipWelcome() }
        )
    }

    // Dynamic Version-Based "What's New in This Version" Guide
    val guideDelta = guideUiState.deltaReport
    if (
        guideUiState.showWhatsNewPrompt &&
        guideDelta != null &&
        guideDelta.newOrModifiedSteps.isNotEmpty() &&
        !isCriticalOrCaptureActive &&
        !showWhatsAppInvitePopup &&
        !guideUiState.showGuideHub &&
        guideUiState.activeWalkthrough == null
    ) {
        WhatsNewGuideDialog(
            installedVersion = guideDelta.installedVersion,
            installedChannel = guideDelta.installedChannel,
            changedSteps = guideDelta.newOrModifiedSteps,
            onShowMe = { step -> viewModel.beginnerGuideController.showSingleWhatsNewFeature(step) },
            onExploreUpdates = { viewModel.beginnerGuideController.exploreWhatsNew() },
            onMaybeLater = { viewModel.beginnerGuideController.dismissWhatsNewLater() }
        )
    }

    // Interactive Adaptive Spotlight Walkthrough Overlay (never blocks active capture/recording)
    val activeWalkthrough = guideUiState.activeWalkthrough
    if (
        activeWalkthrough != null &&
        !isRecordingVideo &&
        !isCapturingPhoto
    ) {
        BackHandler {
            viewModel.beginnerGuideController.skipActiveWalkthrough()
        }
        GuideSpotlightOverlay(
            session = activeWalkthrough,
            anchorRegistry = guideAnchorRegistry,
            onNext = { viewModel.beginnerGuideController.nextWalkthroughStep() },
            onBack = { viewModel.beginnerGuideController.previousWalkthroughStep() },
            onSkip = { viewModel.beginnerGuideController.skipActiveWalkthrough() }
        )
    }

    // Brief Completion Confirmation Banner
    GuideCompletionBanner(
        completedTitle = guideUiState.completedTourBannerTitle,
        onDismiss = { viewModel.beginnerGuideController.dismissCompletedBanner() }
    )

    com.example.ui.loader.CtecsStartupLoader(
        state = startupLoaderState,
        onRetry = { viewModel.retryStartupInitialization() }
    )

    // Contextual Location Permission Rationale (only when opening a GPS-dependent feature without permission)
    if (showLocationPermissionRationale) {
        com.example.ui.legal.ContextualPermissionRationaleDialog(
            title = "Location Access for GPS Features",
            message = "CTECS uses your device location only when needed for GPS chainage tracking, route matching, mini-map positioning, and local weather updates. Denying this permission will not block unrelated features.",
            isCameraPermission = false,
            onContinue = {
                showLocationPermissionRationale = false
                locationRationaleDismissedThisSession = true
                locationPermissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    )
                )
            },
            onNotNow = {
                showLocationPermissionRationale = false
                locationRationaleDismissedThisSession = true
            }
        )
    }

    // Dedicated Dynamic App Usage Statistics Page (accessible independently from Settings)
    if (showUsageStatistics) {
        BackHandler {
            showUsageStatistics = false
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent()
                        }
                    }
                }
        ) {
            com.example.ui.analytics.UsageStatisticsScreen(
                analyticsStore = viewModel.localUsageAnalytics,
                onNavigateBack = { showUsageStatistics = false },
                modifier = Modifier.fillMaxSize()
            )
        }
    }
    }
}

@Composable
internal fun RouteImportProgressDialog(
    progress: RouteImportProgress,
    onCancel: () -> Unit
) {
    val c = com.example.ui.theme.CtecsTheme.colors
    androidx.compose.material3.AlertDialog(
        onDismissRequest = {},
        containerColor = c.surface,
        titleContentColor = c.textPrimary,
        textContentColor = c.textSecondary,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.testTag("route_import_progress_dialog"),
        title = {
            Text(
                text = "Importing KMZ / KML",
                color = c.textPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = progress.fileName,
                    color = c.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${progress.stage} (${progress.percent}%)",
                    color = c.textMuted,
                    fontSize = 12.sp
                )
                androidx.compose.material3.LinearProgressIndicator(
                    progress = { (progress.percent / 100f).coerceIn(0.05f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(3.dp)),
                    color = c.accent,
                    trackColor = c.secondarySurface
                )
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(
                onClick = onCancel,
                modifier = Modifier.testTag("route_import_cancel_button")
            ) {
                Text(
                    text = "Cancel",
                    color = c.error,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    )
}

@Composable
internal fun UnsupportedKmlFileDialog(
    fileName: String,
    onConvertFile: () -> Unit,
    onCancel: () -> Unit
) {
    val c = com.example.ui.theme.CtecsTheme.colors
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onCancel,
        containerColor = c.surface,
        titleContentColor = c.textPrimary,
        textContentColor = c.textSecondary,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.testTag("unsupported_kml_dialog"),
        title = {
            Text(
                text = "KMZ / KML File Not Supported",
                color = c.textPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (fileName.isNotBlank()) {
                    Text(
                        text = fileName,
                        color = c.accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = "This file is too large or complex to process here. Please convert it using the KMZ/KML Converter.",
                    color = c.textSecondary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            }
        },
        confirmButton = {
            androidx.compose.material3.Button(
                onClick = onConvertFile,
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                    containerColor = c.accent,
                    contentColor = c.onAccent
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.testTag("unsupported_kml_convert_button")
            ) {
                Text(
                    text = "Convert File",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        },
        dismissButton = {
            androidx.compose.material3.TextButton(
                onClick = onCancel,
                modifier = Modifier.testTag("unsupported_kml_cancel_button")
            ) {
                Text(
                    text = "Cancel",
                    color = c.textSecondary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    )
}

@Composable
fun AnimatedGlassToast(
    toastMessage: ToastMessage?,
    onDismiss: () -> Unit
) {
    var activeMessage by remember { mutableStateOf(toastMessage) }

    LaunchedEffect(toastMessage?.id) {
        if (toastMessage != null) {
            activeMessage = toastMessage
            val hasDetails = !toastMessage.subtitle.isNullOrBlank()
            val durationMs = when {
                toastMessage.type == ToastType.WARNING || toastMessage.type == ToastType.ERROR -> 3_400L
                toastMessage.type == ToastType.SUCCESS && hasDetails -> 3_600L
                else -> 2_200L
            }
            kotlinx.coroutines.delay(durationMs)
            onDismiss()
        }
    }

    val displayMessage = toastMessage ?: activeMessage
    val c = com.example.ui.theme.CtecsTheme.colors
    val accentColor = when (displayMessage?.type) {
        ToastType.SUCCESS -> c.success
        ToastType.ERROR -> c.error
        ToastType.WARNING -> c.warning
        ToastType.SETTINGS_SAVED -> c.accentSecondary
        ToastType.MODE_CHANGE -> c.accent
        ToastType.INFO, null -> c.accent
    }

    val isWarningOrError = displayMessage?.type == ToastType.WARNING || displayMessage?.type == ToastType.ERROR
    val statusDotAlpha = if (toastMessage != null && isWarningOrError) {
        val pulse = rememberInfiniteTransition(label = "status_pill_dot")
        pulse.animateFloat(
            initialValue = 0.55f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1200, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "status_pill_dot_alpha"
        ).value
    } else {
        1f
    }

    // Non-blocking top-center host: touches outside the tiny pill pass straight to Home content.
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.statusBars)
            .padding(top = 6.dp),
        contentAlignment = Alignment.TopCenter
    ) {
        androidx.compose.animation.AnimatedVisibility(
            visible = toastMessage != null && displayMessage != null,
            enter = slideInVertically(
                initialOffsetY = { -it / 3 },
                animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing)
            ) + fadeIn(animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing)),
            exit = slideOutVertically(
                targetOffsetY = { -it / 3 },
                animationSpec = tween(durationMillis = 160, easing = FastOutLinearInEasing)
            ) + fadeOut(animationSpec = tween(durationMillis = 160, easing = FastOutLinearInEasing))
        ) {
            displayMessage?.let { msg ->
                val hasExplicitSubtitle = !msg.subtitle.isNullOrBlank()
                val titleText = remember(msg.message, msg.type, hasExplicitSubtitle) {
                    if (hasExplicitSubtitle) {
                        msg.message
                            .removePrefix("✓ ")
                            .removePrefix("✕ ")
                            .removePrefix("⚠ ")
                            .removePrefix("⚡ ")
                            .removePrefix("ℹ ")
                            .trim()
                    } else {
                        formatSmartTinyFeedback(msg.message, msg.type)
                    }
                }
                val iconVector = remember(titleText, msg.type) {
                    val lower = titleText.lowercase()
                    when {
                        lower.contains("gps lost") || lower.contains("gps offline") || lower.contains("signal lost") -> Icons.Rounded.GpsOff
                        lower.contains("gps") -> Icons.Rounded.GpsFixed
                        lower.contains("weather") || lower.contains("temperature") -> Icons.Rounded.WbSunny
                        lower.contains("calibration") -> Icons.Rounded.Tune
                        msg.type == ToastType.SUCCESS -> Icons.Rounded.CheckCircle
                        msg.type == ToastType.WARNING -> Icons.Rounded.WarningAmber
                        msg.type == ToastType.ERROR -> Icons.Rounded.ErrorOutline
                        else -> Icons.Rounded.Info
                    }
                }
                val pillShape = if (hasExplicitSubtitle) RoundedCornerShape(16.dp) else RoundedCornerShape(999.dp)
                val pillBg = if (c.isDark) c.elevatedSurface.copy(alpha = 0.88f) else c.surface.copy(alpha = 0.94f)

                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clickable(onClickLabel = "Dismiss status") { onDismiss() },
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        shape = pillShape,
                        color = pillBg,
                        border = BorderStroke(0.75.dp, accentColor.copy(alpha = if (c.isDark) 0.34f else 0.24f)),
                        tonalElevation = 0.dp,
                        shadowElevation = 4.dp,
                        modifier = Modifier
                            .testTag("tiny_glass_toast")
                            .widthIn(max = if (hasExplicitSubtitle) 340.dp else 264.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .background(accentColor.copy(alpha = 0.14f))
                            ) {
                                Icon(
                                    imageVector = iconVector,
                                    contentDescription = titleText,
                                    tint = accentColor.copy(alpha = statusDotAlpha),
                                    modifier = Modifier.size(11.dp)
                                )
                            }
                            Column(verticalArrangement = Arrangement.Center) {
                                Text(
                                    text = titleText,
                                    color = c.textPrimary,
                                    fontSize = 10.5.sp,
                                    lineHeight = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = 0.1.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (hasExplicitSubtitle) {
                                    Text(
                                        text = msg.subtitle.orEmpty(),
                                        color = if (isWarningOrError) accentColor.copy(alpha = 0.92f) else c.textSecondary,
                                        fontSize = 9.sp,
                                        lineHeight = 11.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Transforms verbose toast messages and file paths into concise, smart, tiny feedback labels.
 */
private fun formatSmartTinyFeedback(message: String, type: ToastType): String {
    val clean = message
        .removePrefix("✓ ")
        .removePrefix("✕ ")
        .removePrefix("⚠ ")
        .removePrefix("⚡ ")
        .removePrefix("ℹ ")
        .trim()

    val lower = clean.lowercase()

    return when {
        lower.startsWith("video saved") || lower.contains("dynamic overlays") -> "Video Saved"
        lower.startsWith("photo saved") -> "Photo Saved"
        lower.contains("gps location & chainage refreshed") || lower.contains("gps refreshed") -> "GPS Synced"
        lower.contains("failed to refresh gps") -> "GPS Offline"
        lower.contains("file name format") -> "Format Saved"
        lower.contains("custom logo imported") -> "Logo Added"
        lower.contains("custom logo removed") -> "Logo Removed"
        lower.contains("failed to load logo") -> "Logo Failed"
        lower.contains("export failed") -> "Export Failed"
        lower.contains("project imported") -> "Imported"
        lower.contains("project & strech updated") || lower.contains("project updated") -> "Project Saved"
        lower.startsWith("deleted ") && lower.contains("photo") -> {
            val count = clean.filter { it.isDigit() }
            if (count.isNotEmpty()) "$count Deleted" else "Deleted"
        }
        lower.startsWith("activity updated:") -> "Activity Set"
        lower.startsWith("comment set:") -> "Comment Set"
        lower.contains("comment cleared") -> "Comment Cleared"
        lower.contains("audio recording") -> {
            if (lower.contains("enabled") || lower.contains("on")) "Audio On" else "Audio Off"
        }
        lower.startsWith("theme:") -> {
            val mode = clean.substringAfter(":").trim()
            "Theme $mode"
        }
        lower.startsWith("road alignment:") -> "Road Linked"
        lower.contains("hdr mode") -> {
            if (lower.contains("active") || lower.contains("on")) "HDR On" else "HDR Off"
        }
        lower.contains("horizon level") -> {
            if (lower.contains("on")) "Level On" else "Level Off"
        }
        lower.startsWith("photo resolution:") -> {
            "Photo " + clean.substringAfter(":").trim()
        }
        lower.startsWith("video resolution:") -> {
            "Video " + clean.substringAfter(":").trim()
        }
        lower.contains("finalizing") -> "Saving..."
        lower.contains("update check") -> "Up to date"
        clean.contains(":") -> {
            val prefix = clean.substringBefore(":").trim()
            if (prefix.length in 3..15) prefix else clean.take(15)
        }
        clean.length > 18 -> {
            val words = clean.split(" ")
            if (words.size >= 2) "${words[0]} ${words[1]}" else clean.take(16)
        }
        else -> clean
    }
}
