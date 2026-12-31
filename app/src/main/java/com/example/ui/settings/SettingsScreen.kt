package com.example.ui.settings

import android.net.Uri
import com.example.ui.components.rememberRefreshHapticAction
import com.example.ui.guide.guideAnchor
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.BrandingWatermark
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.outlined.School
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.model.CameraGridMode
import com.example.model.CameraSettings
import com.example.model.CoordinateFormat
import com.example.model.LogoPosition
import com.example.model.LogoShape
import com.example.model.OverlayConfig
import com.example.model.ProjectProfile
import com.example.ui.MainViewModel
import com.example.ui.ToastType
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.PencilArtSectionDivider
import com.example.ui.theme.PencilArtSpacing
import com.example.ui.theme.PencilArtToolbar
import com.example.ui.theme.PencilDraftingSlider
import com.example.ui.theme.PencilHandFontFamily
import com.example.ui.theme.PencilRulerOrientation
import com.example.ui.theme.PencilScaleRuler
import com.example.ui.theme.PencilStrokeStyle
import com.example.ui.theme.SmartFadeDivider
import com.example.ui.theme.computeIntegerSliderTicks
import com.example.ui.theme.ctecsBorderlessInputColors
import com.example.ui.theme.pencilDraftingSheetBackground
import com.example.ui.theme.pencilOutline
import com.example.ui.theme.pencilPaperBackground
import kotlinx.coroutines.delay
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: MainViewModel,
    onNavigateBack: () -> Unit = {},
    onOpenBeginnerGuide: () -> Unit = {},
    onOpenUsageStatistics: (() -> Unit)? = null,
    onOpenHelp: (() -> Unit)? = null,
    initialDestination: SettingsDestination? = null,
    directReturnOnBack: Boolean = false,
    onInitialDestinationConsumed: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var selectedDestination by remember { mutableStateOf<SettingsDestination?>(initialDestination) }
    var shouldDirectReturnOnBack by remember(directReturnOnBack) { mutableStateOf(directReturnOnBack) }
    LaunchedEffect(initialDestination) {
        if (initialDestination != null) {
            selectedDestination = initialDestination
            shouldDirectReturnOnBack = directReturnOnBack
            onInitialDestinationConsumed()
        }
    }
    var expandedCategories by remember { mutableStateOf(emptySet<SettingsCategory>()) }
    var showUsageStatisticsInline by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var isSearchExpanded by remember { mutableStateOf(false) }
    val searchFocusRequester = remember { FocusRequester() }
    val mainListState = rememberLazyListState()
    val searchListState = rememberLazyListState()

    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    val closeSearch: () -> Unit = {
        isSearchExpanded = false
        searchQuery = ""
        focusManager.clearFocus()
        keyboardController?.hide()
    }

    LaunchedEffect(isSearchExpanded, selectedDestination) {
        if (isSearchExpanded && selectedDestination == null) {
            delay(90)
            runCatching { searchFocusRequester.requestFocus() }
            keyboardController?.show()
        }
    }

    BackHandler {
        if (showUsageStatisticsInline) {
            showUsageStatisticsInline = false
        } else if (selectedDestination != null) {
            if (shouldDirectReturnOnBack) {
                onNavigateBack()
            } else {
                selectedDestination = null
            }
        } else if (isSearchExpanded || searchQuery.isNotEmpty()) {
            closeSearch()
        } else {
            onNavigateBack()
        }
    }

    if (showUsageStatisticsInline) {
        com.example.ui.analytics.UsageStatisticsScreen(
            analyticsStore = viewModel.localUsageAnalytics,
            onNavigateBack = { showUsageStatisticsInline = false },
            modifier = modifier
        )
        return
    }

    val context = LocalContext.current
    val currentProject by viewModel.projectProfile.collectAsStateWithLifecycle()
    val currentOverlay by viewModel.overlayConfig.collectAsStateWithLifecycle()
    val currentLocationName by viewModel.currentLocationName.collectAsStateWithLifecycle()
    val latestWeatherObservation by viewModel.latestWeatherObservation.collectAsStateWithLifecycle()
    val currentCameraSettings by viewModel.cameraSettings.collectAsStateWithLifecycle()
    val isFrontCamera by viewModel.isFrontCamera.collectAsStateWithLifecycle()
    val activeRoute by viewModel.activeRouteData.collectAsStateWithLifecycle()
    val locationState by viewModel.locationState.collectAsStateWithLifecycle()
    val lastValidLocation by viewModel.lastValidLocation.collectAsStateWithLifecycle()
    val liveMatchResult by viewModel.liveMatchResult.collectAsStateWithLifecycle()
    val screensaverSettings by viewModel.homeScreensaverSettings.collectAsStateWithLifecycle()
    val navNotificationSettings by viewModel.navigationNotificationSettings.collectAsStateWithLifecycle()
    val kmStoneAlertSettings by viewModel.kmStoneAlertSettings.collectAsStateWithLifecycle()
    val globalVoiceSettings by viewModel.globalVoiceSettings.collectAsStateWithLifecycle()
    val voiceEngineState by viewModel.voiceEngineState.collectAsStateWithLifecycle()
    val compassState by viewModel.compassState.collectAsStateWithLifecycle()
    val mapThemePreference by viewModel.mapThemePreference.collectAsStateWithLifecycle()
    val mapTypePreference by viewModel.mapTypePreference.collectAsStateWithLifecycle()
    val miniMapViewDistance by viewModel.miniMapViewDistancePreference.collectAsStateWithLifecycle()
    val autoProjectSettings by viewModel.autoProjectSettings.collectAsStateWithLifecycle()

    // In-App Update & Dynamic Release Notes States
    val updateUiState by viewModel.updateUiState.collectAsStateWithLifecycle()
    val selectedUpdateChannel by viewModel.selectedUpdateChannel.collectAsStateWithLifecycle()
    val isCheckingUpdate by viewModel.isCheckingUpdate.collectAsStateWithLifecycle()
    val availableUpdate by viewModel.availableUpdate.collectAsStateWithLifecycle()
    val isDownloadingUpdate by viewModel.isDownloadingUpdate.collectAsStateWithLifecycle()
    val updateDownloadProgress by viewModel.updateDownloadProgress.collectAsStateWithLifecycle()
    val updatePreferences by viewModel.updatePreferences.collectAsStateWithLifecycle()
    val updateDownloadHistory by viewModel.updateDownloadHistory.collectAsStateWithLifecycle()
    val releaseHistory by viewModel.releaseHistory.collectAsStateWithLifecycle()
    val isLoadingReleaseNotes by viewModel.isLoadingReleaseNotes.collectAsStateWithLifecycle()
    val releaseNotesError by viewModel.releaseNotesError.collectAsStateWithLifecycle()
    val changelogSourceStatus by viewModel.changelogSourceStatus.collectAsStateWithLifecycle()

    // Non-blocking refresh when user opens Settings / Update section
    LaunchedEffect(Unit) {
        viewModel.onUpdateSectionOpened()
    }

    // Theme State
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()

    var showRestoreDialog by remember { mutableStateOf(false) }
    var isPreviewLandscape by remember { mutableStateOf(false) }
    var paddingTargetMode by remember { mutableStateOf("photo") }
    var previewMediaMode by remember { mutableStateOf("photo") }
    var showTimestampPreviewPopup by remember { mutableStateOf(false) }

    val c = CtecsTheme.colors
    val isDark = c.isDark
    val primaryAccent = c.accent
    val primaryAccentContent = c.onAccent
    val secondaryAccent = c.accentSecondary
    val secondaryAccentContent = c.onAccent
    val timestampAccent = if (isDark) Color(0xFF7B9CFF) else Color(0xFF3B5BDB)
    val timestampAccentContent = Color.White
    val gpsAccent = c.success
    val gpsAccentContent = Color.White
    val videoAccent = c.error

    // Responsive local input states for zero-lag typing across global settings sections
    var pdfPreparedByInput by remember { mutableStateOf(currentOverlay.pdfDefaultPreparedBy) }
    var customFilenamePrefixInput by remember { mutableStateOf(currentCameraSettings.customFilenamePrefix) }
    var customStoragePathInput by remember { mutableStateOf(currentCameraSettings.customStoragePath) }
    LaunchedEffect(currentOverlay.pdfDefaultPreparedBy) {
        if (pdfPreparedByInput != currentOverlay.pdfDefaultPreparedBy) {
            pdfPreparedByInput = currentOverlay.pdfDefaultPreparedBy
        }
    }
    LaunchedEffect(currentCameraSettings.customFilenamePrefix) {
        if (customFilenamePrefixInput != currentCameraSettings.customFilenamePrefix) {
            customFilenamePrefixInput = currentCameraSettings.customFilenamePrefix
        }
    }
    LaunchedEffect(currentCameraSettings.customStoragePath) {
        if (customStoragePathInput != currentCameraSettings.customStoragePath) {
            customStoragePathInput = currentCameraSettings.customStoragePath
        }
    }

    // Dialog states for File Name Format and Signature
    var showFileNameFormatDialog by remember { mutableStateOf(false) }
    var showSignatureDrawDialog by remember { mutableStateOf(false) }
    var showDeviceSoundsDialog by remember { mutableStateOf(false) }

    // Query real camera hardware capabilities
    val cameraHardwareCapabilities = remember(isFrontCamera) {
        com.example.camera.CameraQualityEngine.queryHardwareCapabilities(
            context = context,
            isFrontCamera = isFrontCamera
        )
    }

    // All 5 settings categories start collapsed cleanly; details appear only after opening a setting.

    // Photo picker launcher for custom logo
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                val input = context.contentResolver.openInputStream(uri)
                val targetFile = File(context.filesDir, "custom_user_logo.png")
                input?.use { inStream ->
                    targetFile.outputStream().use { outStream ->
                        inStream.copyTo(outStream)
                    }
                }
                com.example.overlay.LogoProvider.clearCache()
                viewModel.saveOverlayConfigSilent(
                    currentOverlay.copy(
                        showLogo = true,
                        logoPreset = "custom",
                        logoUri = targetFile.absolutePath
                    )
                )
                viewModel.showToast("Custom logo imported successfully")
            } catch (e: Exception) {
                viewModel.showToast("Failed to load logo image")
            }
        }
    }

    val pdfLogoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                val input = context.contentResolver.openInputStream(uri)
                val targetFile = File(context.filesDir, "pdf_default_logo.png")
                input?.use { inStream ->
                    targetFile.outputStream().use { outStream ->
                        inStream.copyTo(outStream)
                    }
                }
                viewModel.saveOverlayConfigSilent(
                    currentOverlay.copy(pdfLogoUri = targetFile.absolutePath)
                )
                viewModel.showToast("PDF default logo saved successfully")
            } catch (e: Exception) {
                viewModel.showToast("Failed to load PDF logo")
            }
        }
    }

    val pdfSignaturePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                val input = context.contentResolver.openInputStream(uri)
                val targetFile = File(context.filesDir, "dpr_signature.png")
                input?.use { inStream ->
                    targetFile.outputStream().use { outStream ->
                        inStream.copyTo(outStream)
                    }
                }
                viewModel.saveOverlayConfigSilent(
                    currentOverlay.copy(pdfSignatureUri = targetFile.absolutePath)
                )
                viewModel.showToast("PDF default signature saved successfully")
            } catch (e: Exception) {
                viewModel.showToast("Failed to load signature image")
            }
        }
    }

    // TTF / OTF Custom Font File Picker Launcher
    val fontPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                val cr = context.contentResolver
                var displayName = "custom_font.ttf"
                cr.query(uri, null, null, null, null)?.use { cursor ->
                    val nameIdx = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0 && cursor.moveToFirst()) {
                        displayName = cursor.getString(nameIdx) ?: "custom_font.ttf"
                    }
                }
                val safeName = displayName.replace("[^a-zA-Z0-9._-]".toRegex(), "_")
                val targetFile = File(context.filesDir, "font_${System.currentTimeMillis()}_$safeName")
                cr.openInputStream(uri)?.use { inStream ->
                    targetFile.outputStream().use { outStream ->
                        inStream.copyTo(outStream)
                    }
                }
                val testTf = android.graphics.Typeface.createFromFile(targetFile)
                if (testTf != null) {
                    val fontLabel = displayName.substringBeforeLast(".")
                    viewModel.saveOverlayConfigSilent(
                        currentOverlay.copy(
                            fontFamily = fontLabel,
                            customFontPath = targetFile.absolutePath,
                            customFontName = displayName
                        )
                    )
                    viewModel.showToast("Custom font loaded: $displayName", ToastType.SUCCESS)
                } else {
                    viewModel.showToast("Invalid font file. Please select a valid TTF/OTF file.", ToastType.ERROR)
                }
            } catch (e: Exception) {
                viewModel.showToast("Failed to load font: ${e.message}", ToastType.ERROR)
            }
        }
    }

    androidx.compose.runtime.CompositionLocalProvider(
        LocalSettingsAutoSaveCoordinator provides viewModel.settingsAutoSaveCoordinator
    ) {
    val isMainSearchActive = selectedDestination == null && (isSearchExpanded || searchQuery.isNotEmpty())
    val onToolbarBackClick: () -> Unit = {
        when {
            selectedDestination != null && shouldDirectReturnOnBack -> onNavigateBack()
            selectedDestination != null -> selectedDestination = null
            isMainSearchActive -> closeSearch()
            else -> onNavigateBack()
        }
    }
    val toolbarTitleSlot: @Composable () -> Unit = {
        androidx.compose.animation.AnimatedVisibility(
            visible = !isMainSearchActive,
            enter = fadeIn(animationSpec = tween(durationMillis = 170, delayMillis = 50)),
            exit = fadeOut(animationSpec = tween(durationMillis = 110))
        ) {
            Text(
                text = selectedDestination?.title ?: "Settings",
                fontFamily = if (c.isPencilArt) com.example.ui.theme.PencilHeadingFontFamily else null,
                fontSize = if (c.isPencilArt) 16.5.sp else 16.sp,
                fontWeight = if (c.isPencilArt) FontWeight.Normal else FontWeight.Bold,
                color = c.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp)
                    .testTag("settings_screen_title")
            )
        }

        androidx.compose.animation.AnimatedVisibility(
            visible = isMainSearchActive,
            enter = fadeIn(animationSpec = tween(durationMillis = 180)) +
                expandHorizontally(
                    animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                    expandFrom = Alignment.End
                ),
            exit = fadeOut(animationSpec = tween(durationMillis = 120)) +
                shrinkHorizontally(
                    animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
                    shrinkTowards = Alignment.End
                )
        ) {
            val pillBg = if (c.isPencilArt) {
                c.surface.copy(alpha = 0.94f)
            } else if (isDark) {
                Color(0xFF141822).copy(alpha = 0.88f)
            } else {
                Color(0xFFF0F4FA).copy(alpha = 0.94f)
            }
            val pillBorder = if (c.isPencilArt) {
                c.outline.copy(alpha = 0.65f)
            } else if (isDark) {
                Color.White.copy(alpha = 0.11f)
            } else {
                Color.Black.copy(alpha = 0.08f)
            }
            val pillShape = RoundedCornerShape(if (c.isPencilArt) 6.dp else 12.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (c.isPencilArt) 34.dp else 36.dp)
                    .clip(pillShape)
                    .background(pillBg)
                    .border(0.75.dp, pillBorder, pillShape)
                    .padding(start = 10.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Icon(
                    imageVector = if (c.isPencilArt) com.example.ui.theme.PencilArtActionIcons.Search else Icons.Default.Search,
                    contentDescription = "Search",
                    tint = c.accent,
                    modifier = Modifier.size(16.dp)
                )
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (searchQuery.isEmpty()) {
                        Text(
                            text = "Search settings",
                            color = c.textMuted,
                            fontFamily = if (c.isPencilArt) PencilHandFontFamily else null,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        singleLine = true,
                        textStyle = androidx.compose.ui.text.TextStyle(
                            color = c.textPrimary,
                            fontFamily = if (c.isPencilArt) PencilHandFontFamily else null,
                            fontSize = 13.sp
                        ),
                        cursorBrush = SolidColor(c.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(
                            onSearch = {
                                keyboardController?.hide()
                                focusManager.clearFocus()
                            }
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(searchFocusRequester)
                            .testTag("settings_search_input")
                    )
                }
                if (searchQuery.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(CircleShape)
                            .clickable { searchQuery = "" }
                            .padding(6.dp)
                            .testTag("settings_search_clear_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (c.isPencilArt) com.example.ui.theme.PencilArtActionIcons.Clear else Icons.Default.Clear,
                            contentDescription = "Clear search",
                            tint = c.textSecondary,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
        }
    }
    val toolbarActionsSlot: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
        if (selectedDestination == SettingsDestination.TIMESTAMP_WATERMARK) {
            IconButton(
                onClick = { showTimestampPreviewPopup = true },
                modifier = Modifier.testTag("top_timestamp_preview_button")
            ) {
                Icon(
                    imageVector = Icons.Default.BrandingWatermark,
                    contentDescription = "Timestamp Live Preview",
                    tint = primaryAccent,
                    modifier = Modifier.size(20.dp)
                )
            }
        } else if (selectedDestination == null) {
            if (isMainSearchActive) {
                IconButton(
                    onClick = closeSearch,
                    modifier = Modifier.testTag("settings_search_close_button")
                ) {
                    Icon(
                        imageVector = if (c.isPencilArt) com.example.ui.theme.PencilArtActionIcons.Close else Icons.Default.Close,
                        contentDescription = "Close search",
                        tint = c.textSecondary,
                        modifier = Modifier.size(19.dp)
                    )
                }
            } else {
                IconButton(
                    onClick = { isSearchExpanded = true },
                    modifier = Modifier.testTag("settings_search_button")
                ) {
                    Icon(
                        imageVector = if (c.isPencilArt) com.example.ui.theme.PencilArtActionIcons.Search else Icons.Default.Search,
                        contentDescription = "Search settings",
                        tint = c.textSecondary,
                        modifier = Modifier.size(19.dp)
                    )
                }
                if (onOpenHelp != null) {
                    Box(modifier = Modifier.padding(end = 4.dp)) {
                        com.example.ui.guide.ContextualHelpIconButton(
                            onClick = onOpenHelp,
                            tag = "settings_help_button"
                        )
                    }
                }
            }
        }
    }

    SettingsLayoutContainer(
        isPencilArt = c.isPencilArt,
        isDark = c.isDark,
        modifier = modifier,
        pencilToolbar = {
            PencilArtToolbar(
                title = selectedDestination?.title ?: "Settings",
                onNavigateBack = onToolbarBackClick,
                backTestTag = "settings_back_button",
                applyStatusBarsPadding = true,
                showBottomRule = true,
                titleContent = toolbarTitleSlot,
                actions = toolbarActionsSlot
            )
        },
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.background)
                    .statusBarsPadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onToolbarBackClick,
                        modifier = Modifier.testTag("settings_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = if (isMainSearchActive) "Close search" else "Back",
                            tint = c.textPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 2.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        toolbarTitleSlot()
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(0.dp),
                        content = toolbarActionsSlot
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (c.isPencilArt) {
                        Modifier
                    } else {
                        Modifier
                            .background(c.background)
                            .padding(innerPadding)
                    }
                )
                .imePadding(),
            contentAlignment = Alignment.TopCenter
        ) {
            // Fixed, non-interactive transparent CTECS logo watermark at subtle visibility
            SettingsWatermarkBackgroundLayer(
                isDark = isDark,
                modifier = Modifier.fillMaxSize()
            )

            val activeDestination = selectedDestination
            if (activeDestination == null) {
                val guideUiState by viewModel.beginnerGuideController.uiState.collectAsStateWithLifecycle()
                val termsAcceptanceState by viewModel.termsAcceptanceState.collectAsStateWithLifecycle()
                SettingsCategoryIndex(
                    searchQuery = searchQuery,
                    mainListState = mainListState,
                    searchListState = searchListState,
                    expandedCategories = expandedCategories,
                    onToggleCategory = { category ->
                        expandedCategories = if (category in expandedCategories) {
                            expandedCategories - category
                        } else {
                            expandedCategories + category
                        }
                    },
                    onOpenDestination = { dest ->
                        focusManager.clearFocus()
                        keyboardController?.hide()
                        shouldDirectReturnOnBack = false
                        selectedDestination = dest
                    },
                    termsAcceptanceState = termsAcceptanceState,
                    guideCompletedSteps = guideUiState.completedStepCount,
                    guideTotalSteps = guideUiState.totalStepCount,
                    onOpenBeginnerGuide = onOpenBeginnerGuide,
                    onOpenUsageStatistics = {
                        focusManager.clearFocus()
                        keyboardController?.hide()
                        if (onOpenUsageStatistics != null) {
                            onOpenUsageStatistics()
                        } else {
                            showUsageStatisticsInline = true
                        }
                    },
                    appInfoContent = {
                        AlwaysVisibleAppInfoSection(
                            isCheckingUpdate = isCheckingUpdate,
                            availableUpdate = availableUpdate,
                            isDownloadingUpdate = isDownloadingUpdate,
                            updateDownloadProgress = updateDownloadProgress,
                            onCheckForUpdate = { viewModel.checkForAppUpdate(isManual = true) },
                            onDownloadAndInstallUpdate = { viewModel.downloadAndInstallUpdate() },
                            onRequestResetDefaults = { showRestoreDialog = true },
                            releaseHistory = releaseHistory,
                            isLoadingReleaseNotes = isLoadingReleaseNotes,
                            releaseNotesError = releaseNotesError,
                            changelogSourceStatus = changelogSourceStatus,
                            onRefreshReleaseNotes = { viewModel.refreshReleaseNotes(forceRefresh = true) },
                            updateUiState = updateUiState,
                            selectedUpdateChannel = selectedUpdateChannel,
                            allowChannelSwitching = !viewModel.appUpdateManager.isStableBuild(),
                            onSelectUpdateChannel = if (viewModel.appUpdateManager.isStableBuild()) {
                                null
                            } else {
                                { viewModel.setUpdateChannel(it) }
                            },
                            onOpenUpdateDetails = { viewModel.openAvailableUpdateDialog() },
                            onInstallDownloadedApk = { viewModel.installDownloadedApkIfReady() },
                            updatePreferences = updatePreferences,
                            updateDownloadHistory = updateDownloadHistory,
                            onPauseUpdateDownload = { viewModel.pauseUpdateDownload() },
                            onResumeUpdateDownload = { viewModel.resumeUpdateDownload() },
                            onCancelUpdateDownload = { viewModel.cancelUpdateDownload() },
                            onAutoCheckChange = { viewModel.setUpdateAutoCheckEnabled(it) },
                            onAutoDownloadChange = { viewModel.setUpdateAutoDownloadEnabled(it) },
                            onWifiOnlyChange = { viewModel.setUpdateWifiOnlyDownload(it) },
                            onAllowMobileDataChange = { viewModel.setUpdateAllowMobileDataDownload(it) },
                            onBackgroundNotificationsChange = { viewModel.setUpdateBackgroundNotificationsEnabled(it) },
                            onClearDownloadHistory = { viewModel.clearUpdateDownloadHistory() }
                        )
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 720.dp)
                        .guideAnchor("settings_categories")
                )
            } else {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalSettingsSectionKey provides activeDestination.sectionKey
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .widthIn(max = 720.dp)
                            .background(Color.Transparent)
                            .pointerInput(Unit) {
                                detectTapGestures(onTap = {
                                    focusManager.clearFocus()
                                    keyboardController?.hide()
                                })
                            }
                            .verticalScroll(rememberScrollState())
                            .padding(
                                horizontal = if (c.isPencilArt) PencilArtSpacing.ContentHorizontalPadding else 16.dp,
                                vertical = if (c.isPencilArt) PencilArtSpacing.HeaderToContentGap else 12.dp
                            )
                            .testTag("settings_detail_${activeDestination.name.lowercase()}")
                    ) {
                        when (activeDestination) {
                            // ====================================================
                            // CAMERA & VIDEO
                            // ====================================================
                            SettingsDestination.CAMERA_VIDEO -> {
                    // Borderless minimalist automatic quality notice (zero manual output/resolution/quality selectors)
                    Text(
                        text = "Automatic maximum native photo & video quality • Adapts to Portrait & Landscape",
                        style = MaterialTheme.typography.bodySmall,
                        fontSize = 11.sp,
                        color = c.textSecondary,
                        modifier = Modifier
                            .padding(bottom = 8.dp)
                            .testTag("settings_auto_output_status")
                    )

                    CompactSwitchRow(
                        title = "Touch to take photo",
                        subtitle = "Tap viewfinder to focus and capture",
                        checked = currentCameraSettings.touchToCapture,
                        onCheckedChange = { viewModel.saveCameraSettingsSilent(currentCameraSettings.copy(touchToCapture = it)) },
                        tag = "switch_touch_to_capture"
                    )

                    CompactSwitchRow(
                        title = "Shutter sound",
                        subtitle = "Play camera shutter audio on photo capture",
                        checked = currentCameraSettings.captureSound,
                        onCheckedChange = { viewModel.saveCameraSettingsSilent(currentCameraSettings.copy(captureSound = it)) },
                        tag = "switch_shutter_sound"
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showDeviceSoundsDialog = true }
                            .padding(vertical = 8.dp)
                            .testTag("settings_device_sounds_button"),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(
                                text = "Device Sounds & Tones",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            val summary = if (!currentCameraSettings.captureSound) {
                                "Muted"
                            } else {
                                currentCameraSettings.photoCaptureSoundTitle.takeIf { it.isNotBlank() } ?: "System Shutter"
                            }
                            Text(
                                text = "Photo capture, video start/stop & focus sounds ($summary)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Icon(
                            imageVector = Icons.Default.VolumeUp,
                            contentDescription = "Configure Device Sounds",
                            tint = primaryAccent,
                            modifier = Modifier.size(24.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Capture & Gallery Effects",
                        style = MaterialTheme.typography.labelLarge,
                        color = primaryAccent,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .padding(vertical = 4.dp)
                            .testTag("section_capture_gallery_effects")
                    )

                    CompactSwitchRow(
                        title = "Photo Preview",
                        subtitle = "Show instant thumbnail preview right after capture",
                        checked = currentCameraSettings.photoPreviewEnabled,
                        onCheckedChange = {
                            viewModel.saveCameraSettingsSilent(currentCameraSettings.copy(photoPreviewEnabled = it))
                        },
                        tag = "switch_photo_preview"
                    )

                    CompactSwitchRow(
                        title = "Shutter Animation",
                        subtitle = "Smooth shutter flash and capture ring feedback",
                        checked = currentCameraSettings.shutterAnimationEnabled,
                        onCheckedChange = {
                            viewModel.saveCameraSettingsSilent(currentCameraSettings.copy(shutterAnimationEnabled = it))
                        },
                        tag = "switch_shutter_animation"
                    )

                    CompactSwitchRow(
                        title = "Gallery Add Animation",
                        subtitle = "Animate captured photo smoothly into Gallery",
                        checked = currentCameraSettings.galleryAddAnimationEnabled,
                        onCheckedChange = {
                            viewModel.saveCameraSettingsSilent(currentCameraSettings.copy(galleryAddAnimationEnabled = it))
                        },
                        tag = "switch_gallery_add_animation"
                    )

                    CompactSwitchRow(
                        title = "Gallery Icon Animation",
                        subtitle = "Subtle pulse on Gallery icon when a photo is added",
                        checked = currentCameraSettings.galleryIconAnimationEnabled,
                        onCheckedChange = {
                            viewModel.saveCameraSettingsSilent(currentCameraSettings.copy(galleryIconAnimationEnabled = it))
                        },
                        tag = "switch_gallery_icon_animation"
                    )

                    CompactSwitchRow(
                        title = "Haptic Feedback",
                        subtitle = "Subtle vibration when photo capture succeeds",
                        checked = currentCameraSettings.captureHapticFeedback,
                        onCheckedChange = {
                            viewModel.saveCameraSettingsSilent(currentCameraSettings.copy(captureHapticFeedback = it))
                        },
                        tag = "switch_capture_haptic"
                    )

                    // Adjustable Preview Duration (0.6s to 3.5s)
                    val previewDurationSec = currentCameraSettings.capturePreviewDurationMs.coerceIn(600, 3500) / 1000f
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Preview Duration",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = String.format(java.util.Locale.US, "%.1fs", previewDurationSec),
                                style = MaterialTheme.typography.labelMedium,
                                color = primaryAccent,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.testTag("label_preview_duration")
                            )
                        }
                        Slider(
                            value = previewDurationSec,
                            onValueChange = { secs ->
                                val roundedMs = ((secs * 10f).toInt() * 100).coerceIn(600, 3500)
                                viewModel.saveCameraSettingsSilent(
                                    currentCameraSettings.copy(capturePreviewDurationMs = roundedMs)
                                )
                            },
                            valueRange = 0.6f..3.5f,
                            steps = 28,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("slider_preview_duration"),
                            colors = SliderDefaults.colors(
                                thumbColor = primaryAccent,
                                activeTrackColor = primaryAccent,
                                inactiveTrackColor = c.secondarySurface
                            )
                        )
                    }

                    // Animation Style: Minimal / Smooth
                    Text(
                        text = "Animation Style",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                    FlowRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        com.example.model.CaptureAnimationStyle.entries.forEach { style ->
                            FilterChip(
                                selected = currentCameraSettings.captureAnimationStyle == style,
                                onClick = {
                                    viewModel.saveCameraSettingsSilent(
                                        currentCameraSettings.copy(captureAnimationStyle = style)
                                    )
                                },
                                label = { Text(style.label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                                modifier = Modifier.testTag("animation_style_${style.name.lowercase()}"),
                                border = null,
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = primaryAccent,
                                    selectedLabelColor = primaryAccentContent,
                                    containerColor = c.secondarySurface,
                                    labelColor = c.textSecondary
                                )
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    CompactSwitchRow(
                        title = "Horizon level indicator",
                        subtitle = "Show alignment level line on viewfinder",
                        checked = currentCameraSettings.showHorizonLevel,
                        onCheckedChange = { viewModel.saveCameraSettingsSilent(currentCameraSettings.copy(showHorizonLevel = it)) },
                        tag = "switch_horizon_level"
                    )

                    CompactSwitchRow(
                        title = "Easy to toggle cameras",
                        subtitle = "Double-tap viewfinder to switch rear and front lenses",
                        checked = currentCameraSettings.easyToggleCameras,
                        onCheckedChange = { viewModel.saveCameraSettingsSilent(currentCameraSettings.copy(easyToggleCameras = it)) },
                        tag = "switch_easy_toggle_cameras"
                    )

                    CompactSwitchRow(
                        title = "Battery save mode",
                        subtitle = "Softly dim viewfinder display to conserve battery",
                        checked = currentCameraSettings.batterySaveMode,
                        onCheckedChange = { viewModel.saveCameraSettingsSilent(currentCameraSettings.copy(batterySaveMode = it)) },
                        tag = "switch_battery_save"
                    )

                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Viewfinder Grid",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        CameraGridMode.entries.forEach { gridMode ->
                            FilterChip(
                                selected = currentCameraSettings.gridMode == gridMode,
                                onClick = { viewModel.saveCameraSettingsSilent(currentCameraSettings.copy(gridMode = gridMode)) },
                                label = { Text(gridMode.label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                                modifier = Modifier.testTag("grid_mode_${gridMode.name.lowercase()}"),
                                border = null,
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = primaryAccent,
                                    selectedLabelColor = primaryAccentContent,
                                    containerColor = c.secondarySurface,
                                    labelColor = c.textSecondary
                                )
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Autofocus Mode",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        com.example.model.CameraAutofocusMode.entries.forEach { afMode ->
                            FilterChip(
                                selected = currentCameraSettings.autofocusMode == afMode,
                                onClick = { viewModel.saveCameraSettingsSilent(currentCameraSettings.copy(autofocusMode = afMode)) },
                                label = { Text(afMode.label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                                modifier = Modifier.testTag("autofocus_mode_${afMode.name.lowercase()}"),
                                border = null,
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = primaryAccent,
                                    selectedLabelColor = primaryAccentContent,
                                    containerColor = c.secondarySurface,
                                    labelColor = c.textSecondary
                                )
                            )
                        }
                    }

                    SmartFadeDivider(modifier = Modifier.padding(vertical = 8.dp))

                    val saveOriginalActive = currentOverlay.saveOriginalImage || currentCameraSettings.saveOriginalAndStamped
                    CompactSwitchRow(
                        title = "Save original photo",
                        subtitle = "Keep un-watermarked copy alongside stamped image",
                        checked = saveOriginalActive,
                        onCheckedChange = { enabled ->
                            viewModel.saveOverlayConfigSilent(currentOverlay.copy(saveOriginalImage = enabled))
                            viewModel.saveCameraSettingsSilent(currentCameraSettings.copy(saveOriginalAndStamped = enabled))
                        },
                        tag = "switch_keep_original"
                    )

                    CompactSwitchRow(
                        title = "Preserve EXIF metadata",
                        subtitle = "Embed GPS, timestamp, and project metadata in JPEG EXIF",
                        checked = currentCameraSettings.preserveExif,
                        onCheckedChange = { viewModel.saveCameraSettingsSilent(currentCameraSettings.copy(preserveExif = it)) },
                        tag = "switch_preserve_exif"
                    )

                    CompactSwitchRow(
                        title = "Front camera mirror",
                        subtitle = "Flip captured front-camera photos horizontally",
                        checked = currentCameraSettings.frontCameraMirror,
                        onCheckedChange = { viewModel.saveCameraSettingsSilent(currentCameraSettings.copy(frontCameraMirror = it)) },
                        tag = "switch_front_mirror"
                    )

                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Video Stabilization",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        com.example.model.VideoStabilizationMode.entries.forEach { stabMode ->
                            FilterChip(
                                selected = currentCameraSettings.videoStabilizationMode == stabMode,
                                enabled = cameraHardwareCapabilities.supportsAnyStabilization || stabMode == com.example.model.VideoStabilizationMode.OFF,
                                onClick = {
                                    viewModel.saveCameraSettingsSilent(
                                        currentCameraSettings.copy(videoStabilizationMode = stabMode)
                                    )
                                },
                                label = { Text(stabMode.label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                                modifier = Modifier.testTag("video_stabilization_${stabMode.name.lowercase()}"),
                                border = null,
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = videoAccent,
                                    selectedLabelColor = Color.White,
                                    containerColor = c.secondarySurface,
                                    labelColor = c.textSecondary
                                )
                            )
                        }
                    }

                    CompactSwitchRow(
                        title = "Record Audio",
                        subtitle = "Include microphone audio track in recorded videos",
                        checked = currentCameraSettings.recordAudio,
                        onCheckedChange = { viewModel.saveCameraSettingsSilent(currentCameraSettings.copy(recordAudio = it)) },
                        tag = "switch_record_audio"
                    )

                    Spacer(modifier = Modifier.height(4.dp))
                    val activeVideoMode = com.example.video.VideoEncodingMode.fromCameraSettings(
                        preset = currentCameraSettings.videoQualityPreset,
                        sizeOptimizationEnabled = currentCameraSettings.videoOutputSizeOptimization
                    )
                    Text(
                        text = "Video File Size",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = activeVideoMode.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = c.textSecondary,
                        fontSize = 11.sp
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        com.example.video.VideoEncodingMode.entries.forEach { encMode ->
                            FilterChip(
                                selected = activeVideoMode == encMode,
                                onClick = {
                                    viewModel.saveCameraSettingsSilent(
                                        currentCameraSettings.copy(
                                            videoQualityPreset = encMode.qualityPreset,
                                            videoOutputSizeOptimization = encMode.sizeOptimizationEnabled
                                        )
                                    )
                                },
                                label = { Text(encMode.title, fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                                modifier = Modifier.testTag("video_encoding_mode_${encMode.name.lowercase()}"),
                                border = null,
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = videoAccent,
                                    selectedLabelColor = Color.White,
                                    containerColor = c.secondarySurface,
                                    labelColor = c.textSecondary
                                )
                            )
                        }
                    }
                            }

                            // ====================================================
                            // TIMESTAMP & WATERMARK
                            // ====================================================
                            SettingsDestination.TIMESTAMP_WATERMARK -> {
                                var isFormatDropdownOpen by remember { mutableStateOf(false) }
                                var isPositionDropdownOpen by remember { mutableStateOf(false) }
                                var isFontDropdownOpen by remember { mutableStateOf(false) }
                                var customFormatText by remember(currentOverlay.timestampFormat) { mutableStateOf(currentOverlay.timestampFormat) }
                                var customHexText by remember(currentOverlay.textColorHex) { mutableStateOf(currentOverlay.textColorHex) }
                                var showCustomFormatInput by remember { mutableStateOf(false) }

                    // ----------------------------------------------------
                    // SUBSECTION 1: DISPLAY & OVERLAY TOGGLES
                    // ----------------------------------------------------
                    Text(
                        text = "DISPLAY & OVERLAY TOGGLES",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = timestampAccent,
                        modifier = Modifier.padding(top = 2.dp, bottom = 4.dp)
                    )

                    CompactSwitchRow(
                        title = "Enable Timestamp Burn-In",
                        subtitle = "Render timestamp onto captured photos & videos",
                        checked = currentOverlay.burnInTimestamp,
                        onCheckedChange = { viewModel.saveOverlayConfigSilent(currentOverlay.copy(burnInTimestamp = it)) },
                        tag = "switch_burn_in_timestamp"
                    )

                    CompactSwitchRow(
                        title = "Current Location Name",
                        subtitle = "Auto-resolve locality via GPS",
                        checked = currentOverlay.showLocationName,
                        onCheckedChange = { viewModel.saveOverlayConfigSilent(currentOverlay.copy(showLocationName = it)) },
                        tag = "switch_show_location_name"
                    )

                    if (currentOverlay.showLocationName) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = c.secondarySurface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 3.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "DETECTED LOCATION",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = timestampAccent,
                                        fontWeight = FontWeight.Bold
                                    )
                                    val displayLoc = currentLocationName.ifBlank {
                                        currentOverlay.lastDetectedLocationName.ifBlank { "Detecting nearby area via GPS..." }
                                    }
                                    Text(
                                        text = displayLoc,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = if (displayLoc.startsWith("Detecting")) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                val triggerLocationNameRefresh = rememberRefreshHapticAction(
                                    isRefreshing = false,
                                    onRefresh = {
                                        viewModel.refreshLocationName()
                                        viewModel.showToast("Refreshing location name...", ToastType.INFO)
                                    }
                                )
                                IconButton(
                                    onClick = triggerLocationNameRefresh,
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = "Refresh Location Name",
                                        tint = timestampAccent,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }

                    CompactSwitchRow(
                        title = "24-Hour Time Format",
                        checked = currentCameraSettings.is24HourFormat,
                        onCheckedChange = { viewModel.saveCameraSettingsSilent(currentCameraSettings.copy(is24HourFormat = it)) },
                        tag = "switch_24_hour"
                    )

                    CompactSwitchRow(
                        title = "Show Project Info",
                        checked = currentOverlay.showProjectInfo,
                        onCheckedChange = { viewModel.saveOverlayConfigSilent(currentOverlay.copy(showProjectInfo = it)) },
                        tag = "switch_show_project"
                    )

                    CompactSwitchRow(
                        title = "Show Compass Heading",
                        checked = currentOverlay.showCompass,
                        onCheckedChange = { viewModel.saveOverlayConfigSilent(currentOverlay.copy(showCompass = it)) },
                        tag = "switch_show_compass"
                    )

                    CompactSwitchRow(
                        title = "Show Altitude",
                        checked = currentOverlay.showAltitude,
                        onCheckedChange = { viewModel.saveOverlayConfigSilent(currentOverlay.copy(showAltitude = it)) },
                        tag = "switch_show_altitude"
                    )

                    CompactSwitchRow(
                        title = "Show GPS Accuracy",
                        checked = currentOverlay.showAccuracy,
                        onCheckedChange = { viewModel.saveOverlayConfigSilent(currentOverlay.copy(showAccuracy = it)) },
                        tag = "switch_show_accuracy"
                    )

                    SmartFadeDivider(modifier = Modifier.padding(vertical = 10.dp))

                    // ----------------------------------------------------
                    // WEATHER INFORMATION (DYNAMIC TIMESTAMP METADATA)
                    // ----------------------------------------------------
                    Text(
                        text = "WEATHER INFORMATION",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = timestampAccent,
                        modifier = Modifier.padding(top = 2.dp, bottom = 4.dp)
                    )

                    CompactSwitchRow(
                        title = "Show Weather Information",
                        subtitle = "Include location & capture-time weather in 4-line timestamp (Default OFF)",
                        checked = currentOverlay.showWeatherInfo,
                        onCheckedChange = {
                            viewModel.saveOverlayConfigSilent(currentOverlay.copy(showWeatherInfo = it))
                            if (it) viewModel.refreshWeather(force = false)
                        },
                        tag = "switch_weather_info"
                    )

                    if (currentOverlay.showWeatherInfo) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 4.dp, top = 2.dp, bottom = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            CompactSwitchRow(
                                title = "Show Temperature",
                                subtitle = "Actual temperature (°C) at capture time",
                                checked = currentOverlay.weatherShowTemperature,
                                onCheckedChange = {
                                    viewModel.saveOverlayConfigSilent(currentOverlay.copy(weatherShowTemperature = it))
                                },
                                tag = "switch_weather_temp"
                            )
                            CompactSwitchRow(
                                title = "Show Weather Condition",
                                subtitle = "Condition label (e.g. Sunny, Partly Cloudy, Rainy)",
                                checked = currentOverlay.weatherShowCondition,
                                onCheckedChange = {
                                    viewModel.saveOverlayConfigSilent(currentOverlay.copy(weatherShowCondition = it))
                                },
                                tag = "switch_weather_condition"
                            )
                            CompactSwitchRow(
                                title = "Show Location Name",
                                subtitle = "Auto-resolved locality paired with weather",
                                checked = currentOverlay.weatherShowLocationName,
                                onCheckedChange = {
                                    viewModel.saveOverlayConfigSilent(currentOverlay.copy(weatherShowLocationName = it))
                                },
                                tag = "switch_weather_location"
                            )
                            CompactSwitchRow(
                                title = "Show GPS Coordinates",
                                subtitle = "Latitude & longitude with N/S & E/W notation",
                                checked = currentOverlay.weatherShowCoordinates,
                                onCheckedChange = {
                                    viewModel.saveOverlayConfigSilent(currentOverlay.copy(weatherShowCoordinates = it))
                                },
                                tag = "switch_weather_coords"
                            )
                            CompactSwitchRow(
                                title = "Show Humidity",
                                subtitle = "Relative humidity (%) at capture time",
                                checked = currentOverlay.weatherShowHumidity,
                                onCheckedChange = {
                                    viewModel.saveOverlayConfigSilent(currentOverlay.copy(weatherShowHumidity = it))
                                },
                                tag = "switch_weather_humidity"
                            )
                            CompactSwitchRow(
                                title = "Show Wind Speed",
                                subtitle = "Wind speed (km/h) at capture time",
                                checked = currentOverlay.weatherShowWindSpeed,
                                onCheckedChange = {
                                    viewModel.saveOverlayConfigSilent(currentOverlay.copy(weatherShowWindSpeed = it))
                                },
                                tag = "switch_weather_wind_speed"
                            )
                            CompactSwitchRow(
                                title = "Show Wind Direction",
                                subtitle = "Compass wind direction (N, NE, NW, etc.)",
                                checked = currentOverlay.weatherShowWindDirection,
                                onCheckedChange = {
                                    viewModel.saveOverlayConfigSilent(currentOverlay.copy(weatherShowWindDirection = it))
                                },
                                tag = "switch_weather_wind_dir"
                            )
                            CompactSwitchRow(
                                title = "Omit Stale Weather (>45 min)",
                                subtitle = "Hide weather automatically when observation is too old",
                                checked = currentOverlay.weatherOmitIfStale,
                                onCheckedChange = {
                                    viewModel.saveOverlayConfigSilent(currentOverlay.copy(weatherOmitIfStale = it))
                                },
                                tag = "switch_weather_omit_stale"
                            )

                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Weather Display Format",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 4.dp, bottom = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                com.example.model.WeatherDisplayFormat.entries.forEach { fmt ->
                                    val selected = currentOverlay.weatherDisplayFormat == fmt
                                    FilterChip(
                                        selected = selected,
                                        onClick = {
                                            viewModel.saveOverlayConfigSilent(
                                                currentOverlay.copy(weatherDisplayFormat = fmt)
                                            )
                                        },
                                        label = {
                                            Text(
                                                text = fmt.displayName,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        },
                                        border = null,
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = timestampAccent,
                                            selectedLabelColor = timestampAccentContent,
                                            containerColor = c.secondarySurface,
                                            labelColor = c.textSecondary
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("chip_weather_format_${fmt.name.lowercase(Locale.US)}")
                                    )
                                }
                            }

                            // Compact Live Timestamp Preview Card showing exact dynamic lines
                            val previewLines = remember(
                                currentOverlay,
                                currentProject,
                                locationState.point,
                                liveMatchResult.displayChainage,
                                currentCameraSettings.coordinateFormat,
                                currentCameraSettings.is24HourFormat,
                                currentLocationName,
                                latestWeatherObservation
                            ) {
                                com.example.overlay.SmartTimestampComposer.composeLines(
                                    config = currentOverlay,
                                    project = currentProject,
                                    location = locationState.point ?: lastValidLocation,
                                    chainageStr = liveMatchResult.displayChainage.takeIf { it != "---" } ?: "",
                                    coordinateFormat = currentCameraSettings.coordinateFormat,
                                    is24HourFormat = currentCameraSettings.is24HourFormat,
                                    timestampMs = System.currentTimeMillis(),
                                    locationName = currentLocationName.ifBlank { currentOverlay.lastDetectedLocationName },
                                    weatherObservation = latestWeatherObservation
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = c.secondarySurface,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("weather_timestamp_live_preview")
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = if (latestWeatherObservation != null) {
                                            "LIVE TIMESTAMP PREVIEW (${latestWeatherObservation!!.source})"
                                        } else {
                                            "LIVE TIMESTAMP PREVIEW (WEATHER WAITING FOR GPS/NETWORK)"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = timestampAccent,
                                        fontWeight = FontWeight.Bold
                                    )
                                    previewLines.forEach { line ->
                                        Text(
                                            text = line,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }
                            }
                        }
                    }

                    SmartFadeDivider(modifier = Modifier.padding(vertical = 10.dp))

                    // ----------------------------------------------------
                    // SUBSECTION 2: DROPDOWN - TIMESTAMP FORMAT PRESETS
                    // ----------------------------------------------------
                    Text(
                        text = "TIMESTAMP FORMAT PRESETS",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = timestampAccent,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )

                    val formatPresets = listOf(
                        "dd-MM-yyyy HH:mm:ss" to "DD-MM-YYYY HH:mm:ss (Standard 24H)",
                        "dd/MM/yyyy HH:mm:ss" to "DD/MM/YYYY HH:mm:ss (Slash 24H)",
                        "yyyy-MM-dd HH:mm:ss" to "YYYY-MM-DD HH:mm:ss (ISO-8601)",
                        "dd MMM yyyy, HH:mm:ss" to "DD MMM YYYY, HH:mm:ss (Short Month)",
                        "HH:mm:ss" to "HH:mm:ss (24-Hour Time Only)",
                        "hh:mm:ss a" to "hh:mm:ss a (12-Hour Time Only)",
                        "dd MMMM yyyy h:mm a" to "DD MMMM YYYY h:mm a (Full Month 12H)",
                        "MM/dd/yyyy h:mm:ss a" to "MM/DD/YYYY h:mm:ss a (US Format)",
                        "dd-MMM-yyyy HH:mm" to "DD-MMM-YYYY HH:mm (Compact)",
                        "EEE, dd MMM yyyy HH:mm" to "EEE, DD MMM YYYY HH:mm (With Day)"
                    )

                    val currentSampleDate = remember(currentOverlay.timestampFormat) {
                        try {
                            SimpleDateFormat(currentOverlay.timestampFormat, Locale.US).format(Date())
                        } catch (e: Exception) {
                            currentOverlay.timestampFormat
                        }
                    }

                    Box(modifier = Modifier.fillMaxWidth()) {
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = c.secondarySurface),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { isFormatDropdownOpen = true }
                                .padding(vertical = 2.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = currentSampleDate,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = timestampAccent
                                    )
                                    Text(
                                        text = "Pattern: ${currentOverlay.timestampFormat}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Icon(
                                    imageVector = if (isFormatDropdownOpen) Icons.Default.ExpandLess else Icons.Default.ArrowDropDown,
                                    contentDescription = "Select Format",
                                    tint = timestampAccent
                                )
                            }
                        }

                        DropdownMenu(
                            expanded = isFormatDropdownOpen,
                            onDismissRequest = { isFormatDropdownOpen = false },
                            modifier = Modifier
                                .fillMaxWidth(0.92f)
                                .heightIn(max = 380.dp)
                                .background(c.elevatedSurface)
                        ) {
                            formatPresets.forEach { (pattern, label) ->
                                val sample = try {
                                    SimpleDateFormat(pattern, Locale.US).format(Date())
                                } catch (e: Exception) {
                                    pattern
                                }
                                val isSelected = currentOverlay.timestampFormat == pattern
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = sample,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                                    color = if (isSelected) timestampAccent else MaterialTheme.colorScheme.onSurface
                                                )
                                                if (isSelected) {
                                                    Icon(
                                                        imageVector = Icons.Default.Check,
                                                        contentDescription = null,
                                                        tint = timestampAccent,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }
                                            Text(
                                                text = label,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    },
                                    onClick = {
                                        viewModel.saveOverlayConfigSilent(currentOverlay.copy(timestampFormat = pattern))
                                        showCustomFormatInput = false
                                        isFormatDropdownOpen = false
                                    }
                                )
                            }
                            SmartFadeDivider()
                            DropdownMenuItem(
                                text = {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "✍ Custom Format Pattern...",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = primaryAccent
                                        )
                                    }
                                },
                                onClick = {
                                    showCustomFormatInput = true
                                    isFormatDropdownOpen = false
                                }
                            )
                        }
                    }

                    if (showCustomFormatInput || !formatPresets.any { it.first == currentOverlay.timestampFormat }) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = customFormatText,
                                onValueChange = { customFormatText = it },
                                label = { Text("Custom Pattern (e.g. yyyy/MM/dd HH:mm)") },
                                textStyle = MaterialTheme.typography.bodySmall,
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f),
                                colors = ctecsBorderlessInputColors(
                                    containerColor = c.secondarySurface,
                                    accentColor = timestampAccent
                                )
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(
                                onClick = {
                                    if (customFormatText.isNotBlank()) {
                                        try {
                                            SimpleDateFormat(customFormatText, Locale.US).format(Date())
                                            viewModel.saveOverlayConfigSilent(currentOverlay.copy(timestampFormat = customFormatText.trim()))
                                            viewModel.showToast("Custom timestamp format applied", ToastType.SUCCESS)
                                        } catch (e: Exception) {
                                            viewModel.showToast("Invalid date/time format pattern", ToastType.ERROR)
                                        }
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = timestampAccent,
                                    contentColor = timestampAccentContent
                                ),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Text("Apply", color = timestampAccentContent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                        }
                    }

                    SmartFadeDivider(modifier = Modifier.padding(vertical = 10.dp))

                    // ----------------------------------------------------
                    // SUBSECTION 3: DROPDOWN - WATERMARK PLACEMENT POSITION
                    // ----------------------------------------------------
                    Text(
                        text = "WATERMARK PLACEMENT POSITION",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = timestampAccent,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )

                    val placementPositions = listOf(
                        "Top Left",
                        "Top Center",
                        "Top Right",
                        "Center Left",
                        "Center",
                        "Center Right",
                        "Bottom Left",
                        "Bottom Center",
                        "Bottom Right"
                    )

                    Box(modifier = Modifier.fillMaxWidth()) {
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = c.secondarySurface),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { isPositionDropdownOpen = true }
                                .padding(vertical = 2.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = currentOverlay.watermarkPosition,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = timestampAccent
                                    )
                                }
                                Icon(
                                    imageVector = if (isPositionDropdownOpen) Icons.Default.ExpandLess else Icons.Default.ArrowDropDown,
                                    contentDescription = "Select Placement",
                                    tint = timestampAccent
                                )
                            }
                        }

                        DropdownMenu(
                            expanded = isPositionDropdownOpen,
                            onDismissRequest = { isPositionDropdownOpen = false },
                            modifier = Modifier
                                .fillMaxWidth(0.92f)
                                .heightIn(max = 340.dp)
                                .background(c.elevatedSurface)
                        ) {
                            placementPositions.forEach { pos ->
                                val isSelected = currentOverlay.watermarkPosition.equals(pos, ignoreCase = true)
                                DropdownMenuItem(
                                    text = {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = pos,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                                color = if (isSelected) timestampAccent else MaterialTheme.colorScheme.onSurface
                                            )
                                            if (isSelected) {
                                                Icon(
                                                    imageVector = Icons.Default.Check,
                                                    contentDescription = null,
                                                    tint = timestampAccent,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    },
                                    onClick = {
                                        viewModel.saveOverlayConfigSilent(currentOverlay.copy(watermarkPosition = pos))
                                        isPositionDropdownOpen = false
                                    }
                                )
                            }
                        }
                    }

                    SmartFadeDivider(modifier = Modifier.padding(vertical = 10.dp))

                    // ----------------------------------------------------
                    // SUBSECTION 4: DROPDOWN - FONT SELECTION & TYPOGRAPHY
                    // ----------------------------------------------------
                    Text(
                        text = "FONT SELECTION & TYPOGRAPHY",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = timestampAccent,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )

                    val systemFonts = listOf(
                        "Default" to ("System Default" to FontFamily.Default),
                        "Sans-Serif" to ("Roboto / Sans-Serif" to FontFamily.SansSerif),
                        "Serif" to ("Serif Typography" to FontFamily.Serif),
                        "Monospace" to ("Monospace / Terminal" to FontFamily.Monospace),
                        "Cursive" to ("Dancing Script / Cursive" to FontFamily.Cursive)
                    )

                    val activeFontDisplay = when {
                        !currentOverlay.customFontName.isNullOrBlank() -> "Custom: ${currentOverlay.customFontName}"
                        else -> systemFonts.find { it.first.equals(currentOverlay.fontFamily, ignoreCase = true) }?.second?.first ?: currentOverlay.fontFamily
                    }

                    Box(modifier = Modifier.fillMaxWidth()) {
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = c.secondarySurface),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { isFontDropdownOpen = true }
                                .padding(vertical = 2.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = activeFontDisplay,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = timestampAccent
                                    )
                                    Text(
                                        text = "Sample: 03 Nov 2026 • 29.8339°N 77.8893°E",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Icon(
                                    imageVector = if (isFontDropdownOpen) Icons.Default.ExpandLess else Icons.Default.ArrowDropDown,
                                    contentDescription = "Select Font",
                                    tint = timestampAccent
                                )
                            }
                        }

                        DropdownMenu(
                            expanded = isFontDropdownOpen,
                            onDismissRequest = { isFontDropdownOpen = false },
                            modifier = Modifier
                                .fillMaxWidth(0.92f)
                                .heightIn(max = 360.dp)
                                .background(c.elevatedSurface)
                        ) {
                            systemFonts.forEach { (key, details) ->
                                val (label, family) = details
                                val isSelected = currentOverlay.customFontPath.isNullOrBlank() && currentOverlay.fontFamily.equals(key, ignoreCase = true)
                                DropdownMenuItem(
                                    text = {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column {
                                                Text(
                                                    text = label,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                                    fontFamily = family,
                                                    color = if (isSelected) timestampAccent else MaterialTheme.colorScheme.onSurface
                                                )
                                                Text(
                                                    text = "189+320 LHS • 23:45:10",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontFamily = family,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            if (isSelected) {
                                                Icon(
                                                    imageVector = Icons.Default.Check,
                                                    contentDescription = null,
                                                    tint = timestampAccent,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    },
                                    onClick = {
                                        viewModel.saveOverlayConfigSilent(
                                            currentOverlay.copy(
                                                fontFamily = key,
                                                customFontPath = null,
                                                customFontName = null
                                            )
                                        )
                                        isFontDropdownOpen = false
                                    }
                                )
                            }

                            if (!currentOverlay.customFontPath.isNullOrBlank()) {
                                SmartFadeDivider()
                                DropdownMenuItem(
                                    text = {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column {
                                                Text(
                                                    text = "Custom: ${currentOverlay.customFontName ?: "Loaded Font"}",
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    color = gpsAccent
                                                )
                                                Text(
                                                    text = "Imported TTF/OTF File Active",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            Icon(
                                                imageVector = Icons.Default.Check,
                                                contentDescription = null,
                                                tint = gpsAccent,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    },
                                    onClick = { isFontDropdownOpen = false }
                                )
                            }

                            SmartFadeDivider()
                            DropdownMenuItem(
                                text = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.UploadFile,
                                            contentDescription = null,
                                            tint = primaryAccent,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Text(
                                            text = "Import Custom Font (TTF/OTF)...",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = primaryAccent
                                        )
                                    }
                                },
                                onClick = {
                                    isFontDropdownOpen = false
                                    fontPickerLauncher.launch(
                                        arrayOf(
                                            "font/*",
                                            "font/ttf",
                                            "font/otf",
                                            "application/x-font-ttf",
                                            "application/x-font-opentype",
                                            "application/font-sfnt",
                                            "*/*"
                                        )
                                    )
                                }
                            )

                            if (!currentOverlay.customFontPath.isNullOrBlank()) {
                                DropdownMenuItem(
                                    text = {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Delete,
                                                contentDescription = null,
                                                tint = videoAccent,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.width(10.dp))
                                            Text(
                                                text = "Revert to Default Font",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = videoAccent
                                            )
                                        }
                                    },
                                    onClick = {
                                        viewModel.saveOverlayConfigSilent(
                                            currentOverlay.copy(
                                                fontFamily = "Default",
                                                customFontPath = null,
                                                customFontName = null
                                            )
                                        )
                                        isFontDropdownOpen = false
                                    }
                                )
                            }
                        }
                    }

                    SmartFadeDivider(modifier = Modifier.padding(vertical = 10.dp))

                    // ----------------------------------------------------
                    // SUBSECTION 5: FONT & TEXT CUSTOMIZATION
                    // ----------------------------------------------------
                    Text(
                        text = "FONT & TEXT CUSTOMIZATION",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = timestampAccent,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )

                    SliderRow(
                        title = "Font Size (SP)",
                        value = currentOverlay.fontSizeSp,
                        valueRange = 14f..42f,
                        onValueChange = { viewModel.saveOverlayConfigSilent(currentOverlay.copy(fontSizeSp = it)) },
                        valueText = "${currentOverlay.fontSizeSp.toInt()} sp"
                    )

                    Spacer(modifier = Modifier.height(6.dp))
                    Text("Font Weight", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium)
                    val fontWeights = listOf("Regular", "Medium", "Bold", "Italic")
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        fontWeights.forEach { weight ->
                            val isSelected = currentOverlay.fontStyle.equals(weight, ignoreCase = true)
                            FilterChip(
                                selected = isSelected,
                                onClick = { viewModel.saveOverlayConfigSilent(currentOverlay.copy(fontStyle = weight)) },
                                label = { Text(weight, fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                                border = null,
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = timestampAccent,
                                    selectedLabelColor = timestampAccentContent,
                                    containerColor = c.secondarySurface,
                                    labelColor = c.textSecondary
                                ),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Text Alignment", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium)
                    val alignments = listOf("Left", "Center", "Right")
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        alignments.forEach { align ->
                            val isSelected = currentOverlay.textAlignment.equals(align, ignoreCase = true)
                            FilterChip(
                                selected = isSelected,
                                onClick = { viewModel.saveOverlayConfigSilent(currentOverlay.copy(textAlignment = align)) },
                                label = { Text(align, fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                                border = null,
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = timestampAccent,
                                    selectedLabelColor = timestampAccentContent,
                                    containerColor = c.secondarySurface,
                                    labelColor = c.textSecondary
                                ),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    SliderRow(
                        title = "Line Spacing Factor",
                        value = currentOverlay.lineSpacingFactor,
                        valueRange = 0.15f..0.60f,
                        onValueChange = { viewModel.saveOverlayConfigSilent(currentOverlay.copy(lineSpacingFactor = it)) },
                        valueText = String.format(Locale.US, "%.2f", currentOverlay.lineSpacingFactor)
                    )

                    SmartFadeDivider(modifier = Modifier.padding(vertical = 10.dp))

                    // ----------------------------------------------------
                    // SUBSECTION 6: COLOR, STROKE & SHADOW
                    // ----------------------------------------------------
                    Text(
                        text = "TEXT COLOR, OUTLINE & SHADOW",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = timestampAccent,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )

                    val colorPresets = listOf(
                        "#FFFFFF" to "White",
                        "#38BDF8" to "Sky Blue",
                        "#6366F1" to "Indigo",
                        "#22C55E" to "Emerald",
                        "#14B8A6" to "Teal",
                        "#F97316" to "Orange",
                        "#EF4444" to "Crimson",
                        "#EC4899" to "Rose"
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        colorPresets.forEach { (hex, _) ->
                            val isSelected = currentOverlay.textColorHex.equals(hex, ignoreCase = true)
                            val parsedColor = try {
                                Color(android.graphics.Color.parseColor(hex))
                            } catch (e: Exception) {
                                Color.White
                            }
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .clickable {
                                        viewModel.saveOverlayConfigSilent(currentOverlay.copy(textColorHex = hex))
                                        customHexText = hex
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(if (isSelected) timestampAccent.copy(alpha = 0.28f) else c.secondarySurface),
                                    contentAlignment = Alignment.Center
                                ) {
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .background(parsedColor),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (isSelected) {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = null,
                                            tint = if (hex.equals("#FFFFFF", ignoreCase = true)) Color.Black else Color.White,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val parsedCustomColor = try {
                            Color(android.graphics.Color.parseColor(customHexText))
                        } catch (e: Exception) {
                            Color.White
                        }
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(c.secondarySurface)
                                .padding(4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(parsedCustomColor)
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        OutlinedTextField(
                            value = customHexText,
                            onValueChange = { customHexText = it },
                            label = { Text("Custom Hex Color (e.g. #FFFFFF)") },
                            textStyle = MaterialTheme.typography.bodySmall,
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.weight(1f),
                            colors = ctecsBorderlessInputColors(
                                containerColor = c.secondarySurface,
                                accentColor = timestampAccent
                            )
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = {
                                try {
                                    android.graphics.Color.parseColor(customHexText.trim())
                                    viewModel.saveOverlayConfigSilent(currentOverlay.copy(textColorHex = customHexText.trim()))
                                    viewModel.showToast("Custom text color applied", ToastType.SUCCESS)
                                } catch (e: Exception) {
                                    viewModel.showToast("Invalid Hex color (must be #RRGGBB)", ToastType.ERROR)
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = timestampAccent,
                                contentColor = timestampAccentContent
                            ),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("Apply", color = timestampAccentContent, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    SliderRow(
                        title = "Text Opacity",
                        value = currentOverlay.textOpacity * 100f,
                        valueRange = 10f..100f,
                        onValueChange = { viewModel.saveOverlayConfigSilent(currentOverlay.copy(textOpacity = it / 100f)) },
                        valueText = "${(currentOverlay.textOpacity * 100).toInt()}%"
                    )

                    SliderRow(
                        title = "Text Stroke / Outline Width",
                        value = currentOverlay.textStrokeWidthDp,
                        valueRange = 0.0f..4.0f,
                        onValueChange = { viewModel.saveOverlayConfigSilent(currentOverlay.copy(textStrokeWidthDp = it)) },
                        valueText = String.format(Locale.US, "%.1f dp", currentOverlay.textStrokeWidthDp)
                    )

                    CompactSwitchRow(
                        title = "Enable Text Shadow",
                        subtitle = "Render dark contrast outline behind text for high daylight readability",
                        checked = currentOverlay.hasTextShadow,
                        onCheckedChange = { viewModel.saveOverlayConfigSilent(currentOverlay.copy(hasTextShadow = it)) },
                        tag = "switch_has_text_shadow"
                    )

                    SmartFadeDivider(modifier = Modifier.padding(vertical = 10.dp))

                    // ----------------------------------------------------
                    // SUBSECTION 7: BACKGROUND PANEL STYLE
                    // ----------------------------------------------------
                    Text(
                        text = "TEXT BACKGROUND PANEL STYLE",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = timestampAccent,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )

                    val bgStyles = listOf("Transparent", "Translucent", "Solid")
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        bgStyles.forEach { style ->
                            val isSelected = currentOverlay.backgroundStyle.equals(style, ignoreCase = true)
                            FilterChip(
                                selected = isSelected,
                                onClick = {
                                    val newOpacity = when (style) {
                                        "Transparent" -> 0.0f
                                        "Translucent" -> 0.55f
                                        "Solid" -> 0.90f
                                        else -> currentOverlay.backgroundOpacity
                                    }
                                    viewModel.saveOverlayConfigSilent(
                                        currentOverlay.copy(
                                            backgroundStyle = style,
                                            backgroundOpacity = newOpacity
                                        )
                                    )
                                },
                                label = { Text(style, fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                                border = null,
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = timestampAccent,
                                    selectedLabelColor = timestampAccentContent,
                                    containerColor = c.secondarySurface,
                                    labelColor = c.textSecondary
                                ),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    if (currentOverlay.backgroundStyle != "Transparent") {
                        SliderRow(
                            title = "Background Panel Opacity",
                            value = currentOverlay.backgroundOpacity * 100f,
                            valueRange = 10f..100f,
                            onValueChange = { viewModel.saveOverlayConfigSilent(currentOverlay.copy(backgroundOpacity = it / 100f)) },
                            valueText = "${(currentOverlay.backgroundOpacity * 100).toInt()}%"
                        )

                        Spacer(modifier = Modifier.height(4.dp))
                        Text("Background Panel Color", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium)
                        val bgColors = listOf(
                            "#000000" to "Black",
                            "#1E293B" to "Slate",
                            "#0F172A" to "Navy",
                            "#18181B" to "Charcoal"
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            bgColors.forEach { (hex, name) ->
                                val isSelected = currentOverlay.backgroundColorHex.equals(hex, ignoreCase = true)
                                FilterChip(
                                    selected = isSelected,
                                    onClick = { viewModel.saveOverlayConfigSilent(currentOverlay.copy(backgroundColorHex = hex)) },
                                    label = { Text(name, fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                                    border = null,
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = timestampAccent,
                                        selectedLabelColor = timestampAccentContent,
                                        containerColor = c.secondarySurface,
                                        labelColor = c.textSecondary
                                    ),
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    SmartFadeDivider(modifier = Modifier.padding(vertical = 10.dp))

                    // ----------------------------------------------------
                    // SUBSECTION 8: MANUAL OVERLAY PADDING CONTROLS
                    // ----------------------------------------------------
                    Text(
                        text = "MANUAL OVERLAY PADDING",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = timestampAccent,
                        modifier = Modifier.padding(bottom = 4.dp)
                    )

                    CompactSwitchRow(
                        title = "Same Padding for Photo & Video",
                        checked = currentOverlay.useSamePaddingForPhotoAndVideo,
                        onCheckedChange = { isSame ->
                            viewModel.saveOverlayConfigSilent(
                                currentOverlay.copy(
                                    useSamePaddingForPhotoAndVideo = isSame,
                                    videoPaddingTopDp = if (isSame) currentOverlay.photoPaddingTopDp else currentOverlay.videoPaddingTopDp,
                                    videoPaddingBottomDp = if (isSame) currentOverlay.photoPaddingBottomDp else currentOverlay.videoPaddingBottomDp,
                                    videoPaddingLeftDp = if (isSame) currentOverlay.photoPaddingLeftDp else currentOverlay.videoPaddingLeftDp,
                                    videoPaddingRightDp = if (isSame) currentOverlay.photoPaddingRightDp else currentOverlay.videoPaddingRightDp
                                )
                            )
                        },
                        tag = "switch_same_padding_photo_video"
                    )

                    if (!currentOverlay.useSamePaddingForPhotoAndVideo) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = paddingTargetMode == "photo",
                                onClick = { paddingTargetMode = "photo" },
                                label = { Text("Photo Padding", fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                                border = null,
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = timestampAccent,
                                    selectedLabelColor = timestampAccentContent,
                                    containerColor = c.secondarySurface,
                                    labelColor = c.textSecondary
                                ),
                                modifier = Modifier.weight(1f)
                            )
                            FilterChip(
                                selected = paddingTargetMode == "video",
                                onClick = { paddingTargetMode = "video" },
                                label = { Text("Video Padding", fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                                border = null,
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = timestampAccent,
                                    selectedLabelColor = timestampAccentContent,
                                    containerColor = c.secondarySurface,
                                    labelColor = c.textSecondary
                                ),
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    val isTargetVideo = !currentOverlay.useSamePaddingForPhotoAndVideo && paddingTargetMode == "video"
                    val currentTopPad = if (isTargetVideo) currentOverlay.videoPaddingTopDp else currentOverlay.photoPaddingTopDp
                    val currentBottomPad = if (isTargetVideo) currentOverlay.videoPaddingBottomDp else currentOverlay.photoPaddingBottomDp
                    val currentLeftPad = if (isTargetVideo) currentOverlay.videoPaddingLeftDp else currentOverlay.photoPaddingLeftDp
                    val currentRightPad = if (isTargetVideo) currentOverlay.videoPaddingRightDp else currentOverlay.photoPaddingRightDp

                    PaddingSliderWithDirectInput(
                        title = "Top Padding (0 - 120 dp)",
                        valueDp = currentTopPad,
                        onValueChange = { newVal ->
                            val v = newVal.coerceIn(0, 120)
                            if (currentOverlay.useSamePaddingForPhotoAndVideo) {
                                viewModel.saveOverlayConfigSilent(currentOverlay.copy(photoPaddingTopDp = v, videoPaddingTopDp = v))
                            } else if (isTargetVideo) {
                                viewModel.saveOverlayConfigSilent(currentOverlay.copy(videoPaddingTopDp = v))
                            } else {
                                viewModel.saveOverlayConfigSilent(currentOverlay.copy(photoPaddingTopDp = v))
                            }
                        }
                    )

                    PaddingSliderWithDirectInput(
                        title = "Bottom Padding (0 - 120 dp)",
                        valueDp = currentBottomPad,
                        onValueChange = { newVal ->
                            val v = newVal.coerceIn(0, 120)
                            if (currentOverlay.useSamePaddingForPhotoAndVideo) {
                                viewModel.saveOverlayConfigSilent(currentOverlay.copy(photoPaddingBottomDp = v, videoPaddingBottomDp = v))
                            } else if (isTargetVideo) {
                                viewModel.saveOverlayConfigSilent(currentOverlay.copy(videoPaddingBottomDp = v))
                            } else {
                                viewModel.saveOverlayConfigSilent(currentOverlay.copy(photoPaddingBottomDp = v))
                            }
                        }
                    )

                    PaddingSliderWithDirectInput(
                        title = "Left Padding (0 - 120 dp)",
                        valueDp = currentLeftPad,
                        onValueChange = { newVal ->
                            val v = newVal.coerceIn(0, 120)
                            if (currentOverlay.useSamePaddingForPhotoAndVideo) {
                                viewModel.saveOverlayConfigSilent(currentOverlay.copy(photoPaddingLeftDp = v, videoPaddingLeftDp = v))
                            } else if (isTargetVideo) {
                                viewModel.saveOverlayConfigSilent(currentOverlay.copy(videoPaddingLeftDp = v))
                            } else {
                                viewModel.saveOverlayConfigSilent(currentOverlay.copy(photoPaddingLeftDp = v))
                            }
                        }
                    )

                    PaddingSliderWithDirectInput(
                        title = "Right Padding (0 - 120 dp)",
                        valueDp = currentRightPad,
                        onValueChange = { newVal ->
                            val v = newVal.coerceIn(0, 120)
                            if (currentOverlay.useSamePaddingForPhotoAndVideo) {
                                viewModel.saveOverlayConfigSilent(currentOverlay.copy(photoPaddingRightDp = v, videoPaddingRightDp = v))
                            } else if (isTargetVideo) {
                                viewModel.saveOverlayConfigSilent(currentOverlay.copy(videoPaddingRightDp = v))
                            } else {
                                viewModel.saveOverlayConfigSilent(currentOverlay.copy(photoPaddingRightDp = v))
                            }
                        }
                    )

                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                if (currentOverlay.useSamePaddingForPhotoAndVideo) {
                                    viewModel.saveOverlayConfigSilent(
                                        currentOverlay.copy(
                                            photoPaddingTopDp = 16,
                                            photoPaddingBottomDp = 20,
                                            photoPaddingLeftDp = 16,
                                            photoPaddingRightDp = 16,
                                            videoPaddingTopDp = 16,
                                            videoPaddingBottomDp = 20,
                                            videoPaddingLeftDp = 16,
                                            videoPaddingRightDp = 16
                                        )
                                    )
                                } else if (isTargetVideo) {
                                    viewModel.saveOverlayConfigSilent(
                                        currentOverlay.copy(
                                            videoPaddingTopDp = 16,
                                            videoPaddingBottomDp = 20,
                                            videoPaddingLeftDp = 16,
                                            videoPaddingRightDp = 16
                                        )
                                    )
                                } else {
                                    viewModel.saveOverlayConfigSilent(
                                        currentOverlay.copy(
                                            photoPaddingTopDp = 16,
                                            photoPaddingBottomDp = 20,
                                            photoPaddingLeftDp = 16,
                                            photoPaddingRightDp = 16
                                        )
                                    )
                                }
                                viewModel.showToast("Padding reset to default (Top 16, Bottom 20, Left 16, Right 16 dp)", ToastType.INFO)
                            },
                            shape = RoundedCornerShape(10.dp),
                            elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = timestampAccent.copy(alpha = 0.14f),
                                contentColor = timestampAccent
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Reset Padding", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }

                        Button(
                            onClick = {
                                viewModel.saveOverlayConfigSilent(
                                    currentOverlay.copy(watermarkPosition = "Bottom Right")
                                )
                                viewModel.showToast("Position reset to Bottom Right", ToastType.INFO)
                            },
                            shape = RoundedCornerShape(10.dp),
                            elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = primaryAccent.copy(alpha = 0.14f),
                                contentColor = primaryAccent
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Clear, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Reset Position", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                            }

                            // ====================================================
                            // GPS & COORDINATES
                            // ====================================================
                            SettingsDestination.GPS_COORDINATES -> {
                    CompactSwitchRow(
                        title = "Show GPS Coordinates",
                        checked = currentOverlay.showCoordinates,
                        onCheckedChange = { viewModel.saveOverlayConfigSilent(currentOverlay.copy(showCoordinates = it)) },
                        tag = "switch_show_coordinates"
                    )

                    Spacer(modifier = Modifier.height(if (c.isPencilArt) 4.dp else 6.dp))
                    Text("Coordinate Format", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(if (c.isPencilArt) PencilArtSpacing.ChipSpacing else 6.dp)
                    ) {
                        CoordinateFormat.entries.forEach { format ->
                            val isSelected = currentCameraSettings.coordinateFormat == format
                            FilterChip(
                                selected = isSelected,
                                onClick = { viewModel.saveCameraSettingsSilent(currentCameraSettings.copy(coordinateFormat = format)) },
                                label = {
                                    Text(
                                        format.name,
                                        fontFamily = if (c.isPencilArt) PencilHandFontFamily else null,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                },
                                border = if (c.isPencilArt) {
                                    FilterChipDefaults.filterChipBorder(
                                        enabled = true,
                                        selected = isSelected,
                                        borderColor = c.outline.copy(alpha = 0.55f),
                                        selectedBorderColor = gpsAccent,
                                        borderWidth = 0.9.dp,
                                        selectedBorderWidth = 1.1.dp
                                    )
                                } else null,
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = gpsAccent,
                                    selectedLabelColor = gpsAccentContent,
                                    containerColor = c.secondarySurface,
                                    labelColor = c.textSecondary
                                )
                            )
                        }
                    }

                    SliderRow(
                        title = "Coordinate Decimal Precision",
                        value = currentOverlay.coordinatePrecision.toFloat(),
                        valueRange = 4f..7f,
                        onValueChange = { viewModel.saveOverlayConfigSilent(currentOverlay.copy(coordinatePrecision = it.toInt())) },
                        valueText = "${currentOverlay.coordinatePrecision} Decimals"
                    )

                    Spacer(modifier = Modifier.height(if (c.isPencilArt) 6.dp else 10.dp))
                    if (c.isPencilArt) {
                        PencilArtSectionDivider()
                    } else {
                        SmartFadeDivider()
                    }
                    Spacer(modifier = Modifier.height(if (c.isPencilArt) 4.dp else 8.dp))

                    CompactSwitchRow(
                        title = "Auto Project Switching",
                        checked = autoProjectSettings.enabled,
                        onCheckedChange = { enabled ->
                            viewModel.updateAutoProjectSwitchingSettings(autoProjectSettings.copy(enabled = enabled))
                        },
                        tag = "switch_auto_project_switching"
                    )

                    AnimatedVisibility(visible = autoProjectSettings.enabled) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(if (c.isPencilArt) 5.dp else 6.dp)
                        ) {
                            Text(
                                "Detection Radius",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(if (c.isPencilArt) PencilArtSpacing.ChipSpacing else 6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                com.example.model.AutoProjectSwitchingSettings.RADIUS_PRESET_METRES.forEach { radM ->
                                    val km = (radM / 1000.0).toInt()
                                    val selected = kotlin.math.abs(autoProjectSettings.sanitizedRadiusMetres - radM) < 1.0
                                    FilterChip(
                                        selected = selected,
                                        onClick = {
                                            viewModel.updateAutoProjectSwitchingSettings(
                                                autoProjectSettings.copy(detectionRadiusMetres = radM)
                                            )
                                        },
                                        label = {
                                            Text(
                                                "$km km",
                                                fontFamily = if (c.isPencilArt) PencilHandFontFamily else null,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        },
                                        border = if (c.isPencilArt) {
                                            FilterChipDefaults.filterChipBorder(
                                                enabled = true,
                                                selected = selected,
                                                borderColor = c.outline.copy(alpha = 0.55f),
                                                selectedBorderColor = gpsAccent,
                                                borderWidth = 0.9.dp,
                                                selectedBorderWidth = 1.1.dp
                                            )
                                        } else null,
                                        modifier = Modifier.testTag("auto_project_radius_${km}km"),
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = gpsAccent,
                                            selectedLabelColor = gpsAccentContent,
                                            containerColor = c.secondarySurface,
                                            labelColor = c.textSecondary
                                        )
                                    )
                                }
                            }

                            Text(
                                "GPS Stability Validation",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(if (c.isPencilArt) PencilArtSpacing.ChipSpacing else 6.dp)
                            ) {
                                com.example.model.AutoProjectSwitchingSettings.STABILITY_PRESETS.forEach { count ->
                                    val selected = autoProjectSettings.sanitizedStabilitySamples == count
                                    FilterChip(
                                        selected = selected,
                                        onClick = {
                                            viewModel.updateAutoProjectSwitchingSettings(
                                                autoProjectSettings.copy(stabilityRequiredSamples = count)
                                            )
                                        },
                                        label = {
                                            Text(
                                                "$count fixes",
                                                fontFamily = if (c.isPencilArt) PencilHandFontFamily else null,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        },
                                        border = if (c.isPencilArt) {
                                            FilterChipDefaults.filterChipBorder(
                                                enabled = true,
                                                selected = selected,
                                                borderColor = c.outline.copy(alpha = 0.55f),
                                                selectedBorderColor = gpsAccent,
                                                borderWidth = 0.9.dp,
                                                selectedBorderWidth = 1.1.dp
                                            )
                                        } else null,
                                        modifier = Modifier.testTag("auto_project_stability_$count"),
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = gpsAccent,
                                            selectedLabelColor = gpsAccentContent,
                                            containerColor = c.secondarySurface,
                                            labelColor = c.textSecondary
                                        )
                                    )
                                }
                            }

                            Text(
                                "Switching Margin",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(if (c.isPencilArt) PencilArtSpacing.ChipSpacing else 6.dp)
                            ) {
                                com.example.model.AutoProjectSwitchingSettings.MARGIN_PRESET_METRES.forEach { marginM ->
                                    val selected = kotlin.math.abs(autoProjectSettings.sanitizedSwitchingMarginMetres - marginM) < 1.0
                                    FilterChip(
                                        selected = selected,
                                        onClick = {
                                            viewModel.updateAutoProjectSwitchingSettings(
                                                autoProjectSettings.copy(switchingMarginMetres = marginM)
                                            )
                                        },
                                        label = {
                                            Text(
                                                "${marginM.toInt()} m",
                                                fontFamily = if (c.isPencilArt) PencilHandFontFamily else null,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        },
                                        border = if (c.isPencilArt) {
                                            FilterChipDefaults.filterChipBorder(
                                                enabled = true,
                                                selected = selected,
                                                borderColor = c.outline.copy(alpha = 0.55f),
                                                selectedBorderColor = gpsAccent,
                                                borderWidth = 0.9.dp,
                                                selectedBorderWidth = 1.1.dp
                                            )
                                        } else null,
                                        modifier = Modifier.testTag("auto_project_margin_${marginM.toInt()}m"),
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = gpsAccent,
                                            selectedLabelColor = gpsAccentContent,
                                            containerColor = c.secondarySurface,
                                            labelColor = c.textSecondary
                                        )
                                    )
                                }
                            }
                        }
                    }
                            }

                            // ====================================================
                            // MINI-MAP OVERLAY (Promoted out of nested dropdown)
                            // ====================================================
                            SettingsDestination.MINI_MAP -> {
                                MiniMapSettingsSection(
                                    savedOverlay = currentOverlay,
                                    liveLocation = locationState.point ?: lastValidLocation,
                                    liveBearing = locationState.bearing,
                                    activeRoute = activeRoute,
                                    currentChainage = liveMatchResult.displayChainage.takeIf { it != "---" } ?: "",
                                    currentSide = liveMatchResult.detectedSide,
                                    accentColor = primaryAccent,
                                    accentContentColor = primaryAccentContent,
                                    isExpanded = true,
                                    onToggleExpand = {},
                                    onSaveConfig = { updated -> viewModel.saveOverlayConfig(updated) },
                                    onResetMiniMapDefaults = { viewModel.resetMiniMapDefaults() },
                                    onShowMessage = { msg -> viewModel.showToast(msg, ToastType.INFO) },
                                    viewDistancePreference = miniMapViewDistance,
                                    onUpdateViewDistance = { pref -> viewModel.updateMiniMapViewDistance(pref) },
                                    showCollapseHeader = false
                                )
                            }

                            // ====================================================
                            // LOGO & PDF BRANDING
                            // ====================================================
                            SettingsDestination.LOGO_BRANDING -> {
                                val hasCustomLogo = !currentOverlay.logoUri.isNullOrBlank() && File(currentOverlay.logoUri ?: "").exists()
                    if (!hasCustomLogo) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = c.secondarySurface,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(40.dp)
                                        .clip(CircleShape)
                                        .background(primaryAccent.copy(alpha = 0.14f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AddPhotoAlternate,
                                        contentDescription = null,
                                        tint = primaryAccent,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "Upload your company or project logo",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(bottom = 10.dp),
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                )
                                Button(
                                    onClick = { photoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                                    colors = ButtonDefaults.buttonColors(containerColor = primaryAccent, contentColor = primaryAccentContent),
                                    elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("upload_custom_logo_button")
                                ) {
                                    Icon(Icons.Default.AddPhotoAlternate, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Upload Custom Logo", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    } else {
                        // User Uploaded Logo - Show full, simplified custom logo settings
                        val logoFile = File(currentOverlay.logoUri!!)
                        val logoBitmap = remember(currentOverlay.logoUri) {
                            com.example.overlay.LogoProvider.decodeSampledBitmapFromFile(logoFile.absolutePath, 256)
                        }

                        // Preview & Actions Card
                        Card(
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = c.secondarySurface),
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(52.dp)
                                            .clip(
                                                when (currentOverlay.logoShape) {
                                                    LogoShape.CIRCLE -> CircleShape
                                                    LogoShape.ROUNDED_CORNER -> RoundedCornerShape(currentOverlay.logoCornerRadiusDp.dp)
                                                    LogoShape.ORIGINAL -> RoundedCornerShape(4.dp)
                                                }
                                            )
                                            .background(Color.Black.copy(alpha = 0.15f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (logoBitmap != null) {
                                            Image(
                                                bitmap = logoBitmap.asImageBitmap(),
                                                contentDescription = "Custom Logo",
                                                modifier = Modifier.size(48.dp)
                                            )
                                        } else {
                                            Icon(
                                                imageVector = Icons.Default.AddPhotoAlternate,
                                                contentDescription = null,
                                                tint = primaryAccent
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.width(12.dp))
                                    Column {
                                        Text(
                                            text = "Custom Logo",
                                            fontWeight = FontWeight.Bold,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = logoFile.name,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }

                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    IconButton(
                                        onClick = { photoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                                        modifier = Modifier.testTag("replace_logo_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Refresh,
                                            contentDescription = "Replace Logo",
                                            tint = primaryAccent
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            try { logoFile.delete() } catch (ignored: Exception) {}
                                            com.example.overlay.LogoProvider.clearCache()
                                            viewModel.saveOverlayConfigSilent(currentOverlay.copy(logoUri = null))
                                            viewModel.showToast("Custom logo removed. Default CTECS logo restored.")
                                        },
                                        modifier = Modifier.testTag("remove_logo_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = "Remove Logo",
                                            tint = videoAccent
                                        )
                                    }
                                }
                            }
                        }
                    }

                    CompactSwitchRow(
                            title = "Show Logo Stamp",
                            checked = currentOverlay.showLogo,
                            onCheckedChange = { viewModel.saveOverlayConfigSilent(currentOverlay.copy(showLogo = it)) },
                            tag = "switch_show_logo"
                        )

                        Spacer(modifier = Modifier.height(4.dp))

                        SliderRow(
                            title = "Logo Size (DP)",
                            value = currentOverlay.logoSizeDp.toFloat(),
                            valueRange = 32f..120f,
                            onValueChange = { viewModel.saveOverlayConfigSilent(currentOverlay.copy(logoSizeDp = it.toInt())) },
                            valueText = "${currentOverlay.logoSizeDp} dp"
                        )

                        SliderRow(
                            title = "Logo Opacity",
                            value = currentOverlay.logoOpacity,
                            valueRange = 0.2f..1.0f,
                            onValueChange = { viewModel.saveOverlayConfigSilent(currentOverlay.copy(logoOpacity = it)) },
                            valueText = "${(currentOverlay.logoOpacity * 100).toInt()}%"
                        )

                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Logo Position",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold
                        )
                        FlowRow(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                LogoPosition.TOP_RIGHT to "Top Right",
                                LogoPosition.TOP_LEFT to "Top Left",
                                LogoPosition.BOTTOM_RIGHT to "Bottom Right",
                                LogoPosition.BOTTOM_LEFT to "Bottom Left",
                                LogoPosition.ABOVE_TEXT to "Above Text"
                            ).forEach { (pos, label) ->
                                FilterChip(
                                    selected = currentOverlay.logoPosition == pos,
                                    onClick = { viewModel.saveOverlayConfigSilent(currentOverlay.copy(logoPosition = pos)) },
                                    label = { Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                                    border = null,
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = primaryAccent,
                                        selectedLabelColor = primaryAccentContent,
                                        containerColor = c.secondarySurface,
                                        labelColor = c.textSecondary
                                    )
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Logo Shape",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.Bold
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                LogoShape.ORIGINAL to "Original",
                                LogoShape.ROUNDED_CORNER to "Rounded",
                                LogoShape.CIRCLE to "Circular"
                            ).forEach { (shape, label) ->
                                FilterChip(
                                    selected = currentOverlay.logoShape == shape,
                                    onClick = { viewModel.saveOverlayConfigSilent(currentOverlay.copy(logoShape = shape)) },
                                    label = { Text(label, fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                                    border = null,
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = primaryAccent,
                                        selectedLabelColor = primaryAccentContent,
                                        containerColor = c.secondarySurface,
                                        labelColor = c.textSecondary
                                    )
                                )
                            }
                        }

                        if (currentOverlay.logoShape == LogoShape.ROUNDED_CORNER) {
                            SliderRow(
                                title = "Corner Radius (DP)",
                                value = currentOverlay.logoCornerRadiusDp.toFloat(),
                                valueRange = 2f..32f,
                                onValueChange = { viewModel.saveOverlayConfigSilent(currentOverlay.copy(logoCornerRadiusDp = it.toInt())) },
                                valueText = "${currentOverlay.logoCornerRadiusDp} dp"
                            )
                        }

                    Spacer(modifier = Modifier.height(12.dp))
                    SmartFadeDivider()
                    Spacer(modifier = Modifier.height(10.dp))

                    // Additional independent Custom Text Watermark below logo
                    LogoCustomTextWatermarkSection(
                        config = currentOverlay,
                        primaryAccent = primaryAccent,
                        primaryAccentContent = primaryAccentContent,
                        onUpdateConfig = { updated -> viewModel.saveOverlayConfigSilent(updated) }
                    )

                    Spacer(modifier = Modifier.height(12.dp))
                    SmartFadeDivider()
                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = "PDF DEFAULT LOGO & SIGNATURE",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = primaryAccent
                    )

                        Spacer(modifier = Modifier.height(6.dp))

                        // --- PDF HEADER LOGO ---
                        Text(
                            text = "Default PDF Header Logo",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(4.dp))

                        // Logo Thumbnail Preview if present
                        if (!currentOverlay.pdfLogoUri.isNullOrBlank()) {
                            val pdfLogoFile = File(currentOverlay.pdfLogoUri ?: "")
                            if (pdfLogoFile.exists()) {
                                val pdfLogoBmp = remember(currentOverlay.pdfLogoUri) {
                                    com.example.overlay.LogoProvider.decodeSampledBitmapFromFile(pdfLogoFile.absolutePath, 256)
                                }
                                if (pdfLogoBmp != null) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 4.dp)
                                            .background(c.secondarySurface, RoundedCornerShape(10.dp))
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                        ) {
                                            Image(
                                                bitmap = pdfLogoBmp.asImageBitmap(),
                                                contentDescription = "PDF Header Logo Preview",
                                                modifier = Modifier.height(36.dp)
                                            )
                                            Text(
                                                text = "Active Header Logo (${pdfLogoBmp.width}×${pdfLogoBmp.height}px)",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = gpsAccent
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = { pdfLogoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                                elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = c.secondarySurface,
                                    contentColor = primaryAccent
                                )
                            ) {
                                Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (currentOverlay.pdfLogoUri.isNullOrBlank()) "Upload Header Logo" else "Change Logo", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                            if (!currentOverlay.pdfLogoUri.isNullOrBlank()) {
                                Button(
                                    onClick = { viewModel.saveOverlayConfigSilent(currentOverlay.copy(pdfLogoUri = null)) },
                                    shape = RoundedCornerShape(10.dp),
                                    elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = c.error.copy(alpha = 0.14f),
                                        contentColor = c.error
                                    )
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                                }
                            }
                        }

                        CompactSwitchRow(
                            title = "Include PDF Logo by Default",
                            checked = currentOverlay.includePdfLogoDefault,
                            onCheckedChange = { viewModel.saveOverlayConfigSilent(currentOverlay.copy(includePdfLogoDefault = it)) },
                            tag = "switch_pdf_logo_default"
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        // --- PDF DEFAULT SIGNATURE ---
                        Text(
                            text = "Default PDF Signature",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(4.dp))

                        // Signature Thumbnail Preview if present
                        if (!currentOverlay.pdfSignatureUri.isNullOrBlank()) {
                            val pdfSigFile = File(currentOverlay.pdfSignatureUri ?: "")
                            if (pdfSigFile.exists()) {
                                val pdfSigBmp = remember(currentOverlay.pdfSignatureUri) {
                                    com.example.overlay.LogoProvider.decodeSampledBitmapFromFile(pdfSigFile.absolutePath, 256)
                                }
                                if (pdfSigBmp != null) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 4.dp)
                                            .background(Color.White, RoundedCornerShape(10.dp))
                                            .padding(horizontal = 12.dp, vertical = 6.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                        ) {
                                            Image(
                                                bitmap = pdfSigBmp.asImageBitmap(),
                                                contentDescription = "PDF Signature Preview",
                                                modifier = Modifier.height(40.dp)
                                            )
                                            Text(
                                                text = "Active Signature Stamp",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = gpsAccent
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = { pdfSignaturePickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                                elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = c.secondarySurface,
                                    contentColor = primaryAccent
                                )
                            ) {
                                Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(if (currentOverlay.pdfSignatureUri.isNullOrBlank()) "Upload" else "Change", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Button(
                                onClick = { showSignatureDrawDialog = true },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(10.dp),
                                elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = c.secondarySurface,
                                    contentColor = primaryAccent
                                )
                            ) {
                                Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Draw", fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                            }
                            if (!currentOverlay.pdfSignatureUri.isNullOrBlank()) {
                                Button(
                                    onClick = { viewModel.saveOverlayConfigSilent(currentOverlay.copy(pdfSignatureUri = null)) },
                                    shape = RoundedCornerShape(10.dp),
                                    elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = c.error.copy(alpha = 0.14f),
                                        contentColor = c.error
                                    )
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                                }
                            }
                        }

                        CompactSwitchRow(
                            title = "Include Signature by Default",
                            checked = currentOverlay.includePdfSignatureDefault,
                            onCheckedChange = { viewModel.saveOverlayConfigSilent(currentOverlay.copy(includePdfSignatureDefault = it)) },
                            tag = "switch_pdf_sig_default"
                        )

                        Spacer(modifier = Modifier.height(6.dp))

                        OutlinedTextField(
                            value = pdfPreparedByInput,
                            onValueChange = { newPreparedBy ->
                                pdfPreparedByInput = newPreparedBy
                                viewModel.saveOverlayConfigSilent(currentOverlay.copy(pdfDefaultPreparedBy = newPreparedBy))
                            },
                            label = { Text("Default Prepared By (Engineer Name)") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            colors = ctecsBorderlessInputColors(
                                containerColor = c.secondarySurface,
                                accentColor = primaryAccent
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                            }

                            // ====================================================
                            // STORAGE & FILENAMES
                            // ====================================================
                            SettingsDestination.STORAGE_FILENAMES -> {
                                val currentPresetOption = remember(currentCameraSettings.filenameFormatPreset) {
                                    com.example.model.FilenameFormats.findPreset(currentCameraSettings.filenameFormatPreset)
                                }
                                val dynamicPreview = remember(currentPresetOption, currentProject) {
                                    currentPresetOption.formatDynamicPreview(
                                        project = currentProject.highwayId,
                                        stretch = currentProject.packageSection,
                                        chainage = "189+320",
                                        side = currentProject.roadSide.label,
                                        lane = currentProject.lane,
                                        workType = currentProject.workType,
                                        activity = currentProject.activity
                                    )
                                }

                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { showFileNameFormatDialog = true }
                                        .testTag("file_name_format_card"),
                                    shape = RoundedCornerShape(12.dp),
                                    color = c.secondarySurface
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 12.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "File Name Save Format",
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = c.textPrimary
                                            )
                                            Text(
                                                text = "$dynamicPreview (.jpg / .mp4)",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = primaryAccent,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                            contentDescription = "Choose file name format",
                                            tint = c.textSecondary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }

                    OutlinedTextField(
                        value = customFilenamePrefixInput,
                        onValueChange = { newPrefix ->
                            customFilenamePrefixInput = newPrefix
                            viewModel.saveCameraSettingsSilent(currentCameraSettings.copy(customFilenamePrefix = newPrefix))
                        },
                        label = { Text("Custom Filename Prefix (Optional e.g. NH58_)") },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ctecsBorderlessInputColors(
                            containerColor = c.secondarySurface,
                            accentColor = primaryAccent
                        ),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Characters,
                            imeAction = ImeAction.Next
                        ),
                        keyboardActions = KeyboardActions(
                            onNext = { focusManager.moveFocus(FocusDirection.Down) }
                        )
                    )

                    OutlinedTextField(
                        value = customStoragePathInput,
                        onValueChange = { newPath ->
                            customStoragePathInput = newPath
                            viewModel.saveCameraSettingsSilent(currentCameraSettings.copy(customStoragePath = newPath))
                        },
                        label = { Text("Storage Directory Path") },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ctecsBorderlessInputColors(
                            containerColor = c.secondarySurface,
                            accentColor = primaryAccent
                        ),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                keyboardController?.hide()
                                focusManager.clearFocus()
                            }
                        )
                    )
                            }

                            // ====================================================
                            // APPEARANCE
                            // ====================================================
                            SettingsDestination.APPEARANCE -> {
                                MinimalistThemeSelectorBar(
                                    themeMode = themeMode,
                                    isCurrentlyDark = isDark,
                                    onSelectThemeMode = { mode -> viewModel.setThemeMode(mode) }
                                )
                            }

                            // ====================================================
                            // SCREENSAVER & HUD
                            // ====================================================
                            SettingsDestination.SCREENSAVER -> {
                                ScreensaverSettingsSectionContent(
                                    settings = screensaverSettings,
                                    matchResult = liveMatchResult,
                                    locationState = locationState,
                                    activeRoute = activeRoute,
                                    projectProfile = currentProject,
                                    compassHeading = compassState.azimuthDegrees,
                                    currentLocationName = currentLocationName,
                                    mapThemePreference = mapThemePreference,
                                    mapTypePreference = mapTypePreference,
                                    accentColor = primaryAccent,
                                    secondaryColor = secondaryAccent,
                                    onUpdateSettings = { transform -> viewModel.updateScreensaverSettings(transform) },
                                    onSelectDisplayMode = { mode -> viewModel.setScreensaverDisplayMode(mode) },
                                    onToggleMirror = { enabled -> viewModel.setScreensaverMirrorEnabled(enabled) },
                                    onHudBrightnessChange = { brightness -> viewModel.setScreensaverHudBrightness(brightness) },
                                    onMiniMapOrientationChange = { orientation -> viewModel.setHomeMiniMapOrientation(orientation) },
                                    onMiniMapZoomIn = { viewModel.zoomInHomeMiniMap() },
                                    onMiniMapZoomOut = { viewModel.zoomOutHomeMiniMap() },
                                    onMiniMapRecenter = { viewModel.recenterHomeMiniMap() },
                                    onMiniMapStyleChange = { style -> viewModel.setHomeMiniMapStyle(style) },
                                    onResetDefaults = { viewModel.resetScreensaverSettings() }
                                )
                            }

                            // ====================================================
                            // NAVIGATION NOTIFICATIONS
                            // ====================================================
                            SettingsDestination.NAVIGATION_NOTIFICATIONS -> {
                                NavigationNotificationSettingsSectionContent(
                                    notifSettings = navNotificationSettings,
                                    matchResult = liveMatchResult,
                                    locationState = locationState,
                                    activeRoute = activeRoute,
                                    projectProfile = currentProject,
                                    currentLocationName = currentLocationName,
                                    accentColor = primaryAccent,
                                    onToggleNotificationEnabled = { enabled ->
                                        viewModel.setNavigationNotificationEnabled(enabled)
                                    },
                                    onUpdateNotifSettings = { transform ->
                                        viewModel.updateNavigationNotificationSettings(transform)
                                    },
                                    onResetDefaults = {
                                        viewModel.resetNavigationNotificationSettings()
                                    }
                                )
                            }

                            // ====================================================
                            // KM STONE ALERTS
                            // ====================================================
                            SettingsDestination.GLOBAL_VOICE -> {
                                GlobalVoiceSettingsSectionContent(
                                    settings = globalVoiceSettings,
                                    engineState = voiceEngineState,
                                    accentColor = primaryAccent,
                                    onUpdateSettings = { transform -> viewModel.updateGlobalVoiceSettings(transform) },
                                    onPreview = { viewModel.previewGlobalVoice() },
                                    onRunVoiceTest = { viewModel.runVoiceDiagnosticTest() },
                                    onRefreshVoiceData = { viewModel.refreshVoiceEnvironment() },
                                    onAcceptFallbackEngine = { pkg -> viewModel.acceptSuggestedVoiceEngine(pkg) },
                                    onStopPreview = { com.example.voice.CtecsVoiceManager.stop() },
                                    onRetryEngine = { viewModel.retryVoiceEngine() },
                                    onResetDefaults = { viewModel.resetGlobalVoiceSettings() }
                                )
                            }

                            SettingsDestination.KM_STONE_ALERTS -> {
                                val isKmStoneServiceRunning by viewModel.isKmStoneServiceRunning.collectAsStateWithLifecycle()
                                val kmStoneServiceStatusNote by viewModel.kmStoneServiceStatusNote.collectAsStateWithLifecycle()
                                KmStoneAlertSettingsSectionContent(
                                    settings = kmStoneAlertSettings,
                                    accentColor = primaryAccent,
                                    isMonitoringServiceRunning = isKmStoneServiceRunning,
                                    serviceStatusNote = kmStoneServiceStatusNote,
                                    hasActiveRoute = activeRoute != null,
                                    onUpdateSettings = { transform -> viewModel.updateKmStoneAlertSettings(transform) },
                                    onResetDefaults = { viewModel.resetKmStoneAlertSettings() },
                                    onFeedbackMessage = { msg -> viewModel.showToast(msg, ToastType.INFO) }
                                )
                            }

                            // ====================================================
                            // BACKUP & RESTORE
                            // ====================================================
                            SettingsDestination.BACKUP_RESTORE -> {
                                LaunchedEffect(Unit) {
                                    viewModel.refreshBackupHistory()
                                }
                                BackupRestoreContent(
                                    viewModel = viewModel,
                                    accentColor = primaryAccent,
                                    accentContentColor = primaryAccentContent
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(64.dp))
                    }
                }
            }
        }
    }
    }

    // Restore Defaults Dialog
    if (showRestoreDialog) {
        val dialogColors = com.example.ui.theme.rememberDialogColors()
        AlertDialog(
            onDismissRequest = { showRestoreDialog = false },
            shape = dialogColors.shape,
            containerColor = dialogColors.containerColor,
            tonalElevation = 0.dp,
            title = { Text("Restore Default Settings?", fontWeight = FontWeight.Bold, color = dialogColors.titleColor) },
            text = { Text("All custom project profile names, camera settings, timestamp formats, and logo preferences will be reset to factory defaults.", color = dialogColors.textSecondaryColor) },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.resetAllSettings()
                        showRestoreDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = c.error, contentColor = Color.White),
                    elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("Reset Everything", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showRestoreDialog = false }) {
                    Text("Cancel", color = dialogColors.textSecondaryColor)
                }
            }
        )
    }

    // (KML/KMZ URL import is managed inside Project Settings -> KMZ / KML Management)

    // Modal File Name Format Selection Dialog (Matching reference screenshot)
    if (showFileNameFormatDialog) {
        FileNameFormatDialog(
            currentSelectionId = currentCameraSettings.filenameFormatPreset,
            currentProject = currentProject,
            onSelect = { presetId ->
                viewModel.saveCameraSettingsSilent(currentCameraSettings.copy(filenameFormatPreset = presetId))
                viewModel.showToast("File name format updated")
                showFileNameFormatDialog = false
            },
            onDismiss = { showFileNameFormatDialog = false }
        )
    }

    if (showSignatureDrawDialog) {
        SignatureDrawPadDialog(
            onDismiss = { showSignatureDrawDialog = false },
            onSaveSignature = { drawnBitmap ->
                try {
                    val targetFile = File(context.filesDir, "dpr_signature.png")
                    targetFile.outputStream().use { outStream ->
                        drawnBitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, outStream)
                    }
                    viewModel.saveOverlayConfigSilent(currentOverlay.copy(pdfSignatureUri = targetFile.absolutePath))
                    viewModel.showToast("Signature saved successfully")
                } catch (e: Exception) {
                    viewModel.showToast("Failed to save drawn signature")
                }
                showSignatureDrawDialog = false
            }
        )
    }

    if (showTimestampPreviewPopup) {
        SmartTimestampPreviewDialog(
            overlay = currentOverlay,
            project = currentProject,
            cameraSettings = currentCameraSettings,
            locationName = currentLocationName,
            liveLocation = locationState.point ?: lastValidLocation,
            liveChainage = liveMatchResult.displayChainage.takeIf { it != "---" }.orEmpty(),
            weatherObservation = latestWeatherObservation,
            isLandscape = isPreviewLandscape,
            onToggleOrientation = { isPreviewLandscape = !isPreviewLandscape },
            mediaMode = previewMediaMode,
            onMediaModeChange = { previewMediaMode = it },
            onPositionSelect = { newPos ->
                viewModel.saveOverlayConfigSilent(currentOverlay.copy(watermarkPosition = newPos))
            },
            onDismiss = { showTimestampPreviewPopup = false }
        )
    }

    if (showDeviceSoundsDialog) {
        com.example.ui.camera.DeviceSoundsDialog(
            cameraSettings = currentCameraSettings,
            onUpdateCameraSettings = { updated -> viewModel.saveCameraSettingsSilent(updated) },
            onDismiss = { showDeviceSoundsDialog = false }
        )
    }
}



/**
 * Clean, scrollable modal selection dialog for File Name Formats matching reference screenshot.
 * Displays all 11 format presets dynamically evaluated with current timestamp and highway metadata.
 */
@Composable
private fun FileNameFormatDialog(
    currentSelectionId: String,
    currentProject: ProjectProfile,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val dialogColors = com.example.ui.theme.rememberDialogColors()
    val accentColor = CtecsTheme.colors.accent

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = dialogColors.shape,
        containerColor = dialogColors.containerColor,
        tonalElevation = 0.dp,
        title = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(accentColor.copy(alpha = 0.15f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = "File name format",
                            tint = accentColor,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Text(
                        text = "File name format",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = dialogColors.titleColor
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                SmartFadeDivider(color = accentColor.copy(alpha = 0.55f))
            }
        },
        text = {
            val presets = remember { com.example.model.FilenameFormats.PRESETS }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                presets.forEach { option ->
                    val isSelected = option.id.equals(currentSelectionId, ignoreCase = true)
                    val previewText = option.formatDynamicPreview(
                        project = currentProject.highwayId,
                        stretch = currentProject.packageSection,
                        chainage = "189+320",
                        side = currentProject.roadSide.label,
                        lane = currentProject.lane,
                        workType = currentProject.workType,
                        activity = currentProject.activity
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(option.id) }
                            .padding(vertical = 11.dp, horizontal = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = previewText,
                            fontSize = 13.5.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                            color = if (isSelected) accentColor else dialogColors.textColor,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 10.dp)
                        )
                        RadioButton(
                            selected = isSelected,
                            onClick = { onSelect(option.id) },
                            colors = RadioButtonDefaults.colors(
                                selectedColor = accentColor,
                                unselectedColor = dialogColors.textSecondaryColor
                            )
                        )
                    }
                    SmartFadeDivider()
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = accentColor, fontWeight = FontWeight.Bold)
            }
        }
    )
}

/**
 * On-screen finger/stylus signature drawing pad with live path rendering and smooth saving.
 */
@Composable
private fun SignatureDrawPadDialog(
    onDismiss: () -> Unit,
    onSaveSignature: (android.graphics.Bitmap) -> Unit
) {
    val strokes = remember { mutableStateListOf<List<Offset>>() }
    var currentStroke by remember { mutableStateOf<List<Offset>>(emptyList()) }
    val dialogColors = com.example.ui.theme.rememberDialogColors()
    val accentColor = CtecsTheme.colors.accent

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = dialogColors.shape,
        containerColor = dialogColors.containerColor,
        tonalElevation = 0.dp,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Edit, contentDescription = null, tint = accentColor)
                Text("Draw Digital Signature", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = dialogColors.titleColor)
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "Sign inside the box using your finger or stylus:",
                    fontSize = 12.sp,
                    color = dialogColors.textSecondaryColor
                )
                Spacer(modifier = Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(174.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(accentColor.copy(alpha = 0.16f))
                        .padding(3.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(11.dp))
                            .background(Color.White)
                            .pointerInput(Unit) {
                            detectDragGestures(
                                onDragStart = { offset ->
                                    currentStroke = listOf(offset)
                                },
                                onDrag = { change, _ ->
                                    change.consume()
                                    currentStroke = currentStroke + change.position
                                },
                                onDragEnd = {
                                    if (currentStroke.isNotEmpty()) {
                                        strokes.add(currentStroke)
                                        currentStroke = emptyList()
                                    }
                                }
                            )
                        }
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val strokeStyle = androidx.compose.ui.graphics.drawscope.Stroke(
                            width = 4f,
                            cap = androidx.compose.ui.graphics.StrokeCap.Round,
                            join = androidx.compose.ui.graphics.StrokeJoin.Round
                        )
                        for (stroke in strokes) {
                            if (stroke.size > 1) {
                                val path = androidx.compose.ui.graphics.Path()
                                path.moveTo(stroke.first().x, stroke.first().y)
                                for (i in 1 until stroke.size) {
                                    path.lineTo(stroke[i].x, stroke[i].y)
                                }
                                drawPath(path, Color.Black, style = strokeStyle)
                            }
                        }
                        if (currentStroke.size > 1) {
                            val path = androidx.compose.ui.graphics.Path()
                            path.moveTo(currentStroke.first().x, currentStroke.first().y)
                            for (i in 1 until currentStroke.size) {
                                path.lineTo(currentStroke[i].x, currentStroke[i].y)
                            }
                            drawPath(path, Color.Black, style = strokeStyle)
                        }
                    }
                }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        onClick = {
                            strokes.clear()
                            currentStroke = emptyList()
                        }
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Clear Drawing", color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (strokes.isNotEmpty()) {
                        val bmp = android.graphics.Bitmap.createBitmap(480, 180, android.graphics.Bitmap.Config.ARGB_8888)
                        val canvas = android.graphics.Canvas(bmp)
                        canvas.drawColor(android.graphics.Color.WHITE)
                        val paint = android.graphics.Paint().apply {
                            color = android.graphics.Color.BLACK
                            strokeWidth = 6f
                            style = android.graphics.Paint.Style.STROKE
                            strokeCap = android.graphics.Paint.Cap.ROUND
                            strokeJoin = android.graphics.Paint.Join.ROUND
                            isAntiAlias = true
                        }
                        for (stroke in strokes) {
                            if (stroke.size > 1) {
                                val path = android.graphics.Path()
                                path.moveTo(stroke.first().x, stroke.first().y)
                                for (i in 1 until stroke.size) {
                                    path.lineTo(stroke[i].x, stroke[i].y)
                                }
                                canvas.drawPath(path, paint)
                            }
                        }
                        onSaveSignature(bmp)
                    }
                    onDismiss()
                },
                enabled = strokes.isNotEmpty(),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = Color.White)
            ) {
                Text("Save Signature", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = dialogColors.textSecondaryColor)
            }
        }
    )
}

@Composable
private fun SettingsCategoryIndex(
    searchQuery: String,
    mainListState: LazyListState,
    searchListState: LazyListState,
    expandedCategories: Set<SettingsCategory>,
    onToggleCategory: (SettingsCategory) -> Unit,
    onOpenDestination: (SettingsDestination) -> Unit,
    termsAcceptanceState: com.example.legal.TermsAcceptanceState,
    guideCompletedSteps: Int,
    guideTotalSteps: Int,
    onOpenBeginnerGuide: () -> Unit,
    onOpenUsageStatistics: () -> Unit,
    appInfoContent: @Composable () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    var legalExpanded by remember { mutableStateOf(false) }
    val trimmedQuery = searchQuery.trim()
    val destinationCategoryMap = remember {
        buildMap<SettingsDestination, SettingsCategory> {
            SettingsCategory.entries.forEach { category ->
                category.destinations.forEach { dest ->
                    put(dest, category)
                }
            }
        }
    }
    val filteredDestinations = remember(trimmedQuery) {
        if (trimmedQuery.isEmpty()) {
            emptyList()
        } else {
            SettingsDestination.entries.filter { dest ->
                val categoryTitle = destinationCategoryMap[dest]?.title.orEmpty()
                matchesSearch("${dest.title} $categoryTitle ${dest.searchKeywords}", trimmedQuery)
            }
        }
    }

    LaunchedEffect(trimmedQuery) {
        if (trimmedQuery.isNotEmpty()) {
            searchListState.scrollToItem(0)
        }
    }

    val settingsContext = LocalContext.current
    val whatsAppInviteManager = remember(settingsContext) {
        com.example.community.WhatsAppCommunityInvitationManager(settingsContext)
    }
    var dailyWhatsAppInviteEnabled by remember(whatsAppInviteManager) {
        mutableStateOf(whatsAppInviteManager.isDailyInvitationEnabled())
    }
    val matchesLegalSetting = remember(trimmedQuery) {
        trimmedQuery.isNotEmpty() && matchesSearch(
            "legal privacy terms of use disclaimer permissions third party services accepted version notice",
            trimmedQuery
        )
    }
    val matchesBottomStripSetting = remember(trimmedQuery) {
        trimmedQuery.isNotEmpty() && matchesSearch(
            "beginner guide tutorial whatsapp community invitation daily group",
            trimmedQuery
        )
    }
    val matchesUsageStatistics = remember(trimmedQuery) {
        trimmedQuery.isNotEmpty() && matchesSearch(
            "usage statistics app activity performance analytics sessions battery aod screen time gps duration charts history",
            trimmedQuery
        )
    }

    Box(modifier = modifier.fillMaxSize()) {
        if (trimmedQuery.isNotEmpty()) {
            LazyColumn(
                state = searchListState,
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Transparent)
                    .testTag("settings_category_index"),
                contentPadding = PaddingValues(top = 6.dp, bottom = 22.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                if (filteredDestinations.isEmpty() && !matchesLegalSetting && !matchesBottomStripSetting && !matchesUsageStatistics) {
                    item(key = "search_empty") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 28.dp)
                                .testTag("settings_search_no_results"),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = null,
                                tint = c.textMuted,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "No results",
                                fontSize = 12.5.sp,
                                color = c.textMuted
                            )
                        }
                    }
                } else {
                    if (matchesUsageStatistics) {
                        item(key = "settings_usage_statistics_search") {
                            UsageStatisticsSettingsButton(
                                onClick = onOpenUsageStatistics,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 2.dp)
                            )
                        }
                    }
                    items(filteredDestinations, key = { it.name }) { destination ->
                        val categoryTitle = destinationCategoryMap[destination]?.title
                        val matchedHint = remember(destination, categoryTitle, trimmedQuery) {
                            buildSearchMatchHint(destination, categoryTitle, trimmedQuery)
                        }
                        val searchCardCorner = if (c.isPencilArt) PencilArtSpacing.CardCornerRadius else 12.dp
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp)
                                .clip(RoundedCornerShape(searchCardCorner))
                                .background(
                                    when {
                                        c.isPencilArt -> c.surface.copy(alpha = 0.88f)
                                        c.isDark -> Color(0xFF0E121B).copy(alpha = 0.56f)
                                        else -> Color(0xFFF5F8FC).copy(alpha = 0.72f)
                                    }
                                )
                                .then(
                                    if (c.isPencilArt) {
                                        Modifier.pencilOutline(
                                            color = c.outline.copy(alpha = 0.52f),
                                            strokeWidth = 0.9.dp,
                                            cornerRadius = searchCardCorner
                                        )
                                    } else {
                                        Modifier
                                    }
                                )
                        ) {
                            SettingsDestinationRow(
                                destination = destination,
                                indented = false,
                                searchQuery = trimmedQuery,
                                subtitle = matchedHint,
                                onClick = { onOpenDestination(destination) }
                            )
                        }
                    }
                    if (matchesLegalSetting) {
                        item(key = "settings_legal_privacy_search") {
                            SettingsLegalAndPrivacySection(
                                expanded = true,
                                onToggleExpanded = { legalExpanded = !legalExpanded },
                                termsAcceptanceState = termsAcceptanceState
                            )
                        }
                    }
                    if (matchesBottomStripSetting) {
                        item(key = "settings_bottom_strip_search") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 4.dp)
                            ) {
                                SettingsCompactBottomInfoStrip(
                                    guideCompletedSteps = guideCompletedSteps,
                                    guideTotalSteps = guideTotalSteps,
                                    onOpenBeginnerGuide = onOpenBeginnerGuide,
                                    dailyWhatsAppInviteEnabled = dailyWhatsAppInviteEnabled,
                                    onToggleDailyWhatsAppInvite = { enabled ->
                                        dailyWhatsAppInviteEnabled = enabled
                                        whatsAppInviteManager.setDailyInvitationEnabled(enabled)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                state = mainListState,
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Transparent)
                    .testTag("settings_category_index"),
                contentPadding = PaddingValues(
                    top = PencilArtSpacing.HeaderToContentGap,
                    bottom = if (c.isPencilArt) 14.dp else 22.dp
                ),
                verticalArrangement = Arrangement.spacedBy(if (c.isPencilArt) PencilArtSpacing.CardGap else 5.dp)
            ) {
                // 1. Borderless Compact App Information
                item(key = "settings_app_info_permanent") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 2.dp)
                    ) {
                        appInfoContent()
                    }
                }
                // 3. Borderless Compact Expandable Settings Categories
                items(SettingsCategory.entries, key = { it.name }) { category ->
                    val isExpanded = category in expandedCategories
                    val arrowRotation by animateFloatAsState(
                        targetValue = if (isExpanded) 180f else 0f,
                        animationSpec = tween(durationMillis = 170, easing = FastOutSlowInEasing),
                        label = "settings_category_arrow_${category.id}"
                    )
                    val groupBg by androidx.compose.animation.animateColorAsState(
                        targetValue = when {
                            c.isPencilArt && isExpanded -> c.secondarySurface.copy(alpha = 0.94f)
                            c.isPencilArt -> c.surface.copy(alpha = 0.88f)
                            isExpanded && c.isDark -> Color(0xFF10141D).copy(alpha = 0.78f)
                            isExpanded && !c.isDark -> Color(0xFFF1F5F9).copy(alpha = 0.84f)
                            c.isDark -> Color(0xFF0C0F16).copy(alpha = 0.42f)
                            else -> Color(0xFFF6F8FB).copy(alpha = 0.56f)
                        },
                        animationSpec = tween(durationMillis = 170),
                        label = "settings_category_bg_${category.id}"
                    )
                    val categoryCorner = if (c.isPencilArt) PencilArtSpacing.CardCornerRadius else 14.dp

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .clip(RoundedCornerShape(categoryCorner))
                            .background(groupBg)
                            .then(
                                if (c.isPencilArt) {
                                    Modifier.pencilOutline(
                                        color = c.outline.copy(alpha = if (isExpanded) 0.65f else 0.46f),
                                        strokeWidth = 0.9.dp,
                                        cornerRadius = categoryCorner
                                    )
                                } else {
                                    Modifier
                                }
                            )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 42.dp)
                                .clickable { onToggleCategory(category) }
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                                .testTag("settings_category_${category.name.lowercase()}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = settingsCategoryIcon(category),
                                contentDescription = null,
                                tint = c.accent,
                                modifier = Modifier.size(17.dp)
                            )
                            Text(
                                text = category.title,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = c.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                imageVector = Icons.Default.KeyboardArrowDown,
                                contentDescription = if (isExpanded) "Collapse ${category.title}" else "Expand ${category.title}",
                                tint = c.textMuted,
                                modifier = Modifier
                                    .size(17.dp)
                                    .rotate(arrowRotation)
                            )
                        }

                        AnimatedVisibility(
                            visible = isExpanded,
                            enter = fadeIn(tween(140)) + expandVertically(tween(170)),
                            exit = fadeOut(tween(110)) + shrinkVertically(tween(140))
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 5.dp),
                                verticalArrangement = Arrangement.spacedBy(1.dp)
                            ) {
                                category.destinations.forEach { destination ->
                                    SettingsDestinationRow(
                                        destination = destination,
                                        indented = true,
                                        onClick = { onOpenDestination(destination) }
                                    )
                                }
                            }
                        }
                    }
                }

                // Borderless Compact Expandable Legal & Privacy Section
                item(key = "settings_legal_and_privacy") {
                    SettingsLegalAndPrivacySection(
                        expanded = legalExpanded,
                        onToggleExpanded = { legalExpanded = !legalExpanded },
                        termsAcceptanceState = termsAcceptanceState
                    )
                }

                // Independent Compact Usage Statistics Entry (App Activity & Performance)
                item(key = "settings_usage_statistics_entry") {
                    UsageStatisticsSettingsButton(
                        onClick = onOpenUsageStatistics,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 2.dp)
                    )
                }

                // 4. Borderless Bottom Information Strip: [ Beginner Guide ] [ Community ]
                item(key = "settings_bottom_info_strip") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 2.dp)
                    ) {
                        SettingsCompactBottomInfoStrip(
                            guideCompletedSteps = guideCompletedSteps,
                            guideTotalSteps = guideTotalSteps,
                            onOpenBeginnerGuide = onOpenBeginnerGuide,
                            dailyWhatsAppInviteEnabled = dailyWhatsAppInviteEnabled,
                            onToggleDailyWhatsAppInvite = { enabled ->
                                dailyWhatsAppInviteEnabled = enabled
                                whatsAppInviteManager.setDailyInvitationEnabled(enabled)
                            }
                        )
                    }
                }

                // 5. Minimal Borderless CTECS Footer Credit immediately below the 3-item information strip
                item(key = "settings_developer_credit_footer") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Made with ❤️ madhureddyainala",
                            color = c.textMuted,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("app_info_developer_credit")
                        )
                    }
                }
            }
        }

        if (!c.isPencilArt) {
            // Subtle top smart fade margin blending scrolled content under the borderless header
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .align(Alignment.TopCenter)
                    .background(
                        Brush.verticalGradient(
                            0.0f to c.background,
                            1.0f to Color.Transparent
                        )
                    )
            )

            // Subtle bottom smart fade margin blending scrolled content into the bottom navigation
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(12.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.Transparent,
                            1.0f to c.background
                        )
                    )
            )
        }
    }
}

@Composable
private fun SettingsLayoutContainer(
    isPencilArt: Boolean,
    isDark: Boolean,
    modifier: Modifier = Modifier,
    pencilToolbar: @Composable () -> Unit,
    topBar: @Composable () -> Unit,
    content: @Composable (PaddingValues) -> Unit
) {
    if (isPencilArt) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .pencilDraftingSheetBackground(enabled = true, isDarkGraphite = isDark)
        ) {
            pencilToolbar()
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.TopCenter
            ) {
                content(PaddingValues(0.dp))
            }
        }
    } else {
        Scaffold(
            topBar = topBar,
            containerColor = CtecsTheme.colors.background,
            modifier = modifier,
            content = content
        )
    }
}

@Composable
private fun SettingsDestinationRow(
    destination: SettingsDestination,
    indented: Boolean,
    searchQuery: String = "",
    subtitle: String? = null,
    onClick: () -> Unit
) {
    val c = CtecsTheme.colors
    val highlightBg = c.accent.copy(alpha = if (c.isDark) 0.24f else 0.16f)
    val titleText = remember(destination.title, searchQuery, c.accent, highlightBg) {
        if (searchQuery.isBlank()) AnnotatedString(destination.title)
        else buildHighlightedText(destination.title, searchQuery, c.accent, highlightBg)
    }
    val subtitleText = remember(subtitle, searchQuery, c.accent, highlightBg) {
        when {
            subtitle.isNullOrBlank() -> null
            searchQuery.isBlank() -> AnnotatedString(subtitle)
            else -> buildHighlightedText(subtitle, searchQuery, c.accent, highlightBg)
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 36.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(
                start = if (indented) 38.dp else 12.dp,
                end = 12.dp,
                top = 6.dp,
                bottom = 6.dp
            )
            .testTag("settings_item_${destination.name.lowercase()}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Icon(
            imageVector = settingsDestinationIcon(destination),
            contentDescription = null,
            tint = c.accent,
            modifier = Modifier.size(15.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = titleText,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                color = c.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitleText != null) {
                Text(
                    text = subtitleText,
                    fontSize = 10.5.sp,
                    color = c.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = c.textMuted,
            modifier = Modifier.size(16.dp)
        )
    }
}

@Composable
private fun settingsCategoryIcon(category: SettingsCategory): androidx.compose.ui.graphics.vector.ImageVector {
    val isPencil = com.example.ui.theme.isAppPencilArtTheme()
    return if (isPencil) {
        when (category) {
            SettingsCategory.CAMERA_MEDIA -> com.example.ui.theme.PencilArtIcons.Camera
            SettingsCategory.GPS_MAP -> com.example.ui.theme.PencilArtIcons.GpsCrosshair
            SettingsCategory.NAVIGATION_ALERTS -> com.example.ui.theme.PencilArtIcons.Alarm
            SettingsCategory.DISPLAY_WIDGETS -> com.example.ui.theme.PencilArtIcons.Pencil
            SettingsCategory.BACKUP_SYSTEM -> com.example.ui.theme.PencilArtIcons.Storage
        }
    } else {
        when (category) {
            SettingsCategory.CAMERA_MEDIA -> Icons.Default.CameraAlt
            SettingsCategory.GPS_MAP -> Icons.Default.MyLocation
            SettingsCategory.NAVIGATION_ALERTS -> Icons.Default.NotificationsActive
            SettingsCategory.DISPLAY_WIDGETS -> Icons.Default.Palette
            SettingsCategory.BACKUP_SYSTEM -> Icons.Default.Backup
        }
    }
}

@Composable
private fun settingsDestinationIcon(destination: SettingsDestination): androidx.compose.ui.graphics.vector.ImageVector {
    val isPencil = com.example.ui.theme.isAppPencilArtTheme()
    return if (isPencil) {
        when (destination) {
            SettingsDestination.CAMERA_VIDEO -> com.example.ui.theme.PencilArtIcons.Camera
            SettingsDestination.TIMESTAMP_WATERMARK -> com.example.ui.theme.PencilArtIcons.ChainageMarker
            SettingsDestination.LOGO_BRANDING -> com.example.ui.theme.PencilArtIcons.Gallery
            SettingsDestination.STORAGE_FILENAMES -> com.example.ui.theme.PencilArtIcons.Storage
            SettingsDestination.GPS_COORDINATES -> com.example.ui.theme.PencilArtIcons.GpsCrosshair
            SettingsDestination.MINI_MAP -> com.example.ui.theme.PencilArtIcons.MapFold
            SettingsDestination.NAVIGATION_NOTIFICATIONS -> com.example.ui.theme.PencilArtIcons.NavigationArrow
            SettingsDestination.GLOBAL_VOICE -> com.example.ui.theme.PencilArtIcons.Voice
            SettingsDestination.KM_STONE_ALERTS -> com.example.ui.theme.PencilArtIcons.Alarm
            SettingsDestination.APPEARANCE -> com.example.ui.theme.PencilArtIcons.Pencil
            SettingsDestination.SCREENSAVER -> com.example.ui.theme.PencilArtIcons.SpeedGauge
            SettingsDestination.BACKUP_RESTORE -> com.example.ui.theme.PencilArtIcons.Update
        }
    } else {
        when (destination) {
            SettingsDestination.CAMERA_VIDEO -> Icons.Default.PhotoCamera
            SettingsDestination.TIMESTAMP_WATERMARK -> Icons.Default.BrandingWatermark
            SettingsDestination.LOGO_BRANDING -> Icons.Default.AddPhotoAlternate
            SettingsDestination.STORAGE_FILENAMES -> Icons.Default.Storage
            SettingsDestination.GPS_COORDINATES -> Icons.Default.MyLocation
            SettingsDestination.MINI_MAP -> Icons.Default.Map
            SettingsDestination.NAVIGATION_NOTIFICATIONS -> Icons.Default.NotificationsActive
            SettingsDestination.GLOBAL_VOICE -> Icons.Default.RecordVoiceOver
            SettingsDestination.KM_STONE_ALERTS -> Icons.Default.Vibration
            SettingsDestination.APPEARANCE -> Icons.Default.Palette
            SettingsDestination.SCREENSAVER -> Icons.Default.Bedtime
            SettingsDestination.BACKUP_RESTORE -> Icons.Default.Backup
        }
    }
}

@Composable
private fun CompactSwitchRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String
) {
    val c = CtecsTheme.colors
    val coordinator = LocalSettingsAutoSaveCoordinator.current
    val sectionKey = LocalSettingsSectionKey.current
    val switchTrackColor = c.accent
    val switchThumbColor = c.onAccent

    val dispatchChange: (Boolean) -> Unit = { newValue ->
        if (coordinator != null) {
            coordinator.withControlAction(
                controlTag = tag,
                sectionKeyOverride = sectionKey,
                debounceMs = 0L
            ) {
                onCheckedChange(newValue)
            }
        } else {
            onCheckedChange(newValue)
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clickable { dispatchChange(!checked) }
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = c.textPrimary,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f, fill = false)
                )
                ScopedSettingSaveBadge(settingKey = tag, showLabel = false)
            }
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = c.textSecondary)
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = dispatchChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = switchThumbColor,
                checkedTrackColor = switchTrackColor,
                uncheckedTrackColor = c.secondarySurface,
                uncheckedBorderColor = Color.Transparent
            ),
            modifier = Modifier.testTag(tag)
        )
    }
}

@Composable
private fun SliderRow(
    title: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float> = 0f..100f,
    onValueChange: (Float) -> Unit,
    valueText: String
) {
    val c = CtecsTheme.colors
    val coordinator = LocalSettingsAutoSaveCoordinator.current
    val sectionKey = LocalSettingsSectionKey.current
    val sliderAccent = c.accent
    val sliderTag = remember(sectionKey, title) {
        val cleanTitle = title.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_')
        "slider_${sectionKey.orEmpty()}_$cleanTitle"
    }

    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodySmall,
                    color = c.textPrimary,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f, fill = false)
                )
                ScopedSettingSaveBadge(settingKey = sliderTag, showLabel = false)
            }
            Text(valueText, style = MaterialTheme.typography.labelSmall, color = sliderAccent, fontWeight = FontWeight.Bold)
        }
        val dispatchSliderChange: (Float) -> Unit = { newVal ->
            if (coordinator != null) {
                coordinator.withControlAction(
                    controlTag = sliderTag,
                    sectionKeyOverride = sectionKey,
                    debounceMs = com.example.settings.SettingsAutoSaveCoordinator.CONTINUOUS_INPUT_DEBOUNCE_MS
                ) {
                    onValueChange(newVal)
                }
            } else {
                onValueChange(newVal)
            }
        }
        if (c.isPencilArt) {
            PencilDraftingSlider(
                value = value,
                onValueChange = dispatchSliderChange,
                valueRange = valueRange,
                accentColor = sliderAccent,
                discreteTicks = computeIntegerSliderTicks(valueRange),
                modifier = Modifier.testTag(sliderTag)
            )
        } else {
            Slider(
                value = value,
                onValueChange = dispatchSliderChange,
                valueRange = valueRange,
                colors = SliderDefaults.colors(
                    thumbColor = sliderAccent,
                    activeTrackColor = sliderAccent,
                    inactiveTrackColor = c.secondarySurface
                )
            )
        }
    }
}

@Composable
private fun PaddingSliderWithDirectInput(
    title: String,
    valueDp: Int,
    range: ClosedFloatingPointRange<Float> = 0f..120f,
    onValueChange: (Int) -> Unit
) {
    val c = CtecsTheme.colors
    val padAccent = if (c.isDark) Color(0xFF7B9CFF) else Color(0xFF3B5BDB)
    var textValue by remember(valueDp) { mutableStateOf(valueDp.toString()) }
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                title,
                style = MaterialTheme.typography.bodySmall,
                color = c.textPrimary,
                fontWeight = FontWeight.Medium
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = textValue,
                    onValueChange = { input ->
                        val digits = input.filter { it.isDigit() }.take(3)
                        textValue = digits
                        val parsed = digits.toIntOrNull()
                        if (parsed != null) {
                            onValueChange(parsed.coerceIn(0, 120))
                        } else if (digits.isEmpty()) {
                            onValueChange(0)
                        }
                    },
                    textStyle = MaterialTheme.typography.labelMedium.copy(
                        textAlign = TextAlign.Center,
                        fontWeight = FontWeight.Bold,
                        color = padAccent
                    ),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .width(68.dp)
                        .height(44.dp),
                    shape = RoundedCornerShape(10.dp),
                    colors = ctecsBorderlessInputColors(
                        containerColor = c.secondarySurface,
                        accentColor = padAccent
                    )
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "dp",
                    style = MaterialTheme.typography.labelSmall,
                    color = c.textSecondary
                )
            }
        }
        if (c.isPencilArt) {
            PencilDraftingSlider(
                value = valueDp.toFloat(),
                onValueChange = { onValueChange(it.toInt()) },
                valueRange = range,
                accentColor = padAccent,
                discreteTicks = computeIntegerSliderTicks(range)
            )
        } else {
            Slider(
                value = valueDp.toFloat(),
                onValueChange = { onValueChange(it.toInt()) },
                valueRange = range,
                colors = SliderDefaults.colors(
                    thumbColor = padAccent,
                    activeTrackColor = padAccent,
                    inactiveTrackColor = c.secondarySurface
                )
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SmartTimestampPreviewDialog(
    overlay: OverlayConfig,
    project: ProjectProfile,
    cameraSettings: CameraSettings,
    locationName: String,
    liveLocation: com.example.model.GeoPoint? = null,
    liveChainage: String = "",
    weatherObservation: com.example.model.WeatherObservation? = null,
    isLandscape: Boolean,
    onToggleOrientation: () -> Unit,
    mediaMode: String,
    onMediaModeChange: (String) -> Unit,
    onPositionSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val c = CtecsTheme.colors
    val dialogColors = com.example.ui.theme.rememberDialogColors()
    val accentColor = if (c.isDark) Color(0xFF7B9CFF) else Color(0xFF3B5BDB)
    val secondaryColor = c.accent

    var liveNow by remember { mutableStateOf(Date()) }
    LaunchedEffect(Unit) {
        while (true) {
            liveNow = Date()
            kotlinx.coroutines.delay(1000L)
        }
    }

    val formattedLiveTimestamp = remember(overlay.timestampFormat, cameraSettings.is24HourFormat, liveNow) {
        try {
            SimpleDateFormat(overlay.timestampFormat, Locale.US).format(liveNow)
        } catch (e: Exception) {
            overlay.timestampFormat
        }
    }

    val previewParsedColor = try {
        Color(android.graphics.Color.parseColor(overlay.textColorHex)).copy(alpha = overlay.textOpacity.coerceIn(0.2f, 1.0f))
    } catch (e: Exception) {
        Color.White
    }

    val previewBgParsed = if (overlay.backgroundStyle != "Transparent") {
        try {
            Color(android.graphics.Color.parseColor(overlay.backgroundColorHex)).copy(alpha = overlay.backgroundOpacity.coerceIn(0.1f, 1f))
        } catch (e: Exception) {
            Color.Black.copy(alpha = 0.6f)
        }
    } else {
        Color.Transparent
    }

    val previewFontFamily = when (overlay.fontFamily.lowercase()) {
        "monospace" -> FontFamily.Monospace
        "serif" -> FontFamily.Serif
        "cursive" -> FontFamily.Cursive
        else -> FontFamily.SansSerif
    }

    val previewFontWeight = when (overlay.fontStyle.lowercase()) {
        "bold" -> FontWeight.Bold
        "medium" -> FontWeight.Medium
        else -> FontWeight.Normal
    }

    val previewFontStyle = if (overlay.fontStyle.equals("italic", ignoreCase = true)) FontStyle.Italic else FontStyle.Normal

    val previewTextAlign = when (overlay.textAlignment.lowercase()) {
        "left" -> TextAlign.Start
        "center" -> TextAlign.Center
        else -> TextAlign.End
    }

    val activePreviewPadding = overlay.getEffectivePadding(isVideo = mediaMode == "video")
    val scaledPadLeft = (activePreviewPadding.left * 0.45f).coerceIn(4f, 40f).dp
    val scaledPadRight = (activePreviewPadding.right * 0.45f).coerceIn(4f, 40f).dp
    val scaledPadTop = (activePreviewPadding.top * 0.45f).coerceIn(4f, 40f).dp
    val scaledPadBottom = (activePreviewPadding.bottom * 0.45f).coerceIn(4f, 40f).dp

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = dialogColors.shape,
        containerColor = dialogColors.containerColor,
        tonalElevation = 0.dp,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = accentColor.copy(alpha = 0.15f),
                        modifier = Modifier.size(34.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.BrandingWatermark,
                                contentDescription = null,
                                tint = accentColor,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    Column {
                        Text(
                            text = "Timestamp Preview",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = dialogColors.titleColor
                        )
                        Text(
                            text = "Real-time live watermark & layout simulation",
                            style = MaterialTheme.typography.labelSmall,
                            color = dialogColors.textSecondaryColor
                        )
                    }
                }
                IconButton(onClick = onToggleOrientation) {
                    Icon(
                        imageVector = Icons.Default.RotateRight,
                        contentDescription = "Toggle Portrait/Landscape",
                        tint = secondaryColor
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Mode & Orientation Controls Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = mediaMode == "photo",
                        onClick = { onMediaModeChange("photo") },
                        label = { Text("Photo (4:3)", fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                        border = null,
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = accentColor,
                            selectedLabelColor = Color.White,
                            containerColor = c.secondarySurface,
                            labelColor = c.textSecondary
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = mediaMode == "video",
                        onClick = { onMediaModeChange("video") },
                        label = { Text("Video (16:9)", fontSize = 11.sp, fontWeight = FontWeight.SemiBold) },
                        border = null,
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = accentColor,
                            selectedLabelColor = Color.White,
                            containerColor = c.secondarySurface,
                            labelColor = c.textSecondary
                        ),
                        modifier = Modifier.weight(1f)
                    )
                }

                // Live Preview Canvas Card
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF080B12)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(
                                when {
                                    isLandscape -> 140.dp
                                    mediaMode == "video" -> 165.dp
                                    else -> 205.dp
                                }
                            )
                            .background(Color(0xFF080B12))
                            .padding(
                                start = scaledPadLeft,
                                end = scaledPadRight,
                                top = scaledPadTop,
                                bottom = scaledPadBottom
                            ),
                        contentAlignment = when (overlay.watermarkPosition.lowercase()) {
                            "top left" -> Alignment.TopStart
                            "top center" -> Alignment.TopCenter
                            "top right" -> Alignment.TopEnd
                            "center left" -> Alignment.CenterStart
                            "center" -> Alignment.Center
                            "center right" -> Alignment.CenterEnd
                            "bottom left" -> Alignment.BottomStart
                            "bottom center" -> Alignment.BottomCenter
                            else -> Alignment.BottomEnd
                        }
                    ) {
                        Column(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(previewBgParsed)
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            horizontalAlignment = when (overlay.textAlignment.lowercase()) {
                                "left" -> Alignment.Start
                                "center" -> Alignment.CenterHorizontally
                                else -> Alignment.End
                            }
                        ) {
                            if (overlay.showWeatherInfo) {
                                val dynamicWeatherPreviewLines = com.example.overlay.SmartTimestampComposer.composeLines(
                                    config = overlay,
                                    project = project,
                                    location = liveLocation,
                                    chainageStr = liveChainage.ifBlank { "198+450" },
                                    coordinateFormat = cameraSettings.coordinateFormat,
                                    is24HourFormat = cameraSettings.is24HourFormat,
                                    timestampMs = liveNow.time,
                                    locationName = locationName.ifBlank { overlay.lastDetectedLocationName },
                                    weatherObservation = weatherObservation
                                )
                                dynamicWeatherPreviewLines.forEach { line ->
                                    Text(
                                        text = line,
                                        color = previewParsedColor,
                                        fontSize = 11.sp,
                                        fontFamily = previewFontFamily,
                                        fontWeight = previewFontWeight,
                                        fontStyle = previewFontStyle,
                                        textAlign = previewTextAlign
                                    )
                                }
                            } else {
                                if (overlay.showProjectInfo) {
                                    val highwayPreview = project.buildHighwayText("198+450").ifBlank {
                                        "NH-44 Expansion | 198+450 RHS • DBM"
                                    }
                                    Text(
                                        text = highwayPreview,
                                        color = previewParsedColor,
                                        fontSize = 11.sp,
                                        fontFamily = previewFontFamily,
                                        fontWeight = previewFontWeight,
                                        fontStyle = previewFontStyle,
                                        textAlign = previewTextAlign
                                    )
                                }
                                val commentLine = project.getCustomCommentLine()
                                if (!commentLine.isNullOrBlank()) {
                                    Text(
                                        text = commentLine,
                                        color = Color(0xFF38BDF8),
                                        fontSize = 10.sp,
                                        fontFamily = previewFontFamily,
                                        fontWeight = FontWeight.SemiBold,
                                        textAlign = previewTextAlign
                                    )
                                }
                                if (overlay.showLocationName) {
                                    val locNameDisplay = locationName.ifBlank {
                                        overlay.lastDetectedLocationName.ifBlank { "Dehradun, Uttarakhand" }
                                    }
                                    Text(
                                        text = locNameDisplay,
                                        color = previewParsedColor,
                                        fontSize = 11.sp,
                                        fontFamily = previewFontFamily,
                                        fontWeight = previewFontWeight,
                                        fontStyle = previewFontStyle,
                                        textAlign = previewTextAlign
                                    )
                                }
                                if (overlay.burnInTimestamp) {
                                    Text(
                                        text = formattedLiveTimestamp,
                                        color = previewParsedColor,
                                        fontSize = 11.sp,
                                        fontFamily = previewFontFamily,
                                        fontWeight = previewFontWeight,
                                        fontStyle = previewFontStyle,
                                        textAlign = previewTextAlign
                                    )
                                }
                                if (overlay.showCoordinates || overlay.showAccuracy) {
                                    val coordText = if (overlay.showCoordinates && overlay.showAccuracy) {
                                        "30.3165°N 78.0322°E • ±4m"
                                    } else if (overlay.showCoordinates) {
                                        "30.3165°N 78.0322°E"
                                    } else {
                                        "GPS ±4m"
                                    }
                                    Text(
                                        text = coordText,
                                        color = previewParsedColor,
                                        fontSize = 10.sp,
                                        fontFamily = previewFontFamily,
                                        fontWeight = previewFontWeight,
                                        fontStyle = previewFontStyle,
                                        textAlign = previewTextAlign
                                    )
                                }
                            }
                        }
                    }
                }

                // Quick Position Selector inside Popup
                Text(
                    text = "QUICK POSITION SELECTOR",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = accentColor
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        "Top Left", "Top Center", "Top Right",
                        "Center Left", "Center", "Center Right",
                        "Bottom Left", "Bottom Center", "Bottom Right"
                    ).forEach { pos ->
                        val isSel = overlay.watermarkPosition.equals(pos, ignoreCase = true)
                        FilterChip(
                            selected = isSel,
                            onClick = { onPositionSelect(pos) },
                            label = { Text(pos, fontSize = 10.sp, fontWeight = FontWeight.SemiBold) },
                            border = null,
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = accentColor,
                                selectedLabelColor = Color.White,
                                containerColor = dialogColors.surfaceVariantColor,
                                labelColor = dialogColors.textColor
                            )
                        )
                    }
                }

                // Active Summary Row
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = dialogColors.surfaceVariantColor,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Font: ${overlay.fontFamily} (${overlay.fontSizeSp.toInt()}sp) • Align: ${overlay.textAlignment} • Margins: T${activePreviewPadding.top} B${activePreviewPadding.bottom} L${activePreviewPadding.left} R${activePreviewPadding.right}dp",
                        style = MaterialTheme.typography.labelSmall,
                        color = dialogColors.textSecondaryColor,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = Color.White),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text("Done", fontWeight = FontWeight.Bold)
            }
        }
    )
}

@Composable
private fun UsageStatisticsSettingsButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    val interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.98f else 1f,
        animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing),
        label = "usage_stats_btn_scale"
    )
    val bgBrush = remember(c.isDark, c.isPencilArt, c.accent, c.surface) {
        when {
            c.isPencilArt -> Brush.horizontalGradient(
                0.0f to c.accent.copy(alpha = if (c.isDark) 0.14f else 0.10f),
                0.55f to c.surface.copy(alpha = 0.90f),
                1.0f to c.surface.copy(alpha = 0.86f)
            )
            c.isDark -> Brush.horizontalGradient(
                0.0f to c.accent.copy(alpha = 0.14f),
                0.55f to Color(0xFF101522).copy(alpha = 0.72f),
                1.0f to Color(0xFF0C1018).copy(alpha = 0.54f)
            )
            else -> Brush.horizontalGradient(
                0.0f to c.accent.copy(alpha = 0.10f),
                0.6f to Color(0xFFF1F6FC).copy(alpha = 0.88f),
                1.0f to Color(0xFFEAF2FA).copy(alpha = 0.78f)
            )
        }
    }
    val cardCorner = if (c.isPencilArt) PencilArtSpacing.CardCornerRadius else 12.dp

    Row(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(cardCorner))
            .background(bgBrush)
            .then(
                if (c.isPencilArt) {
                    Modifier.pencilOutline(
                        color = c.accent.copy(alpha = 0.45f),
                        strokeWidth = 0.9.dp,
                        cornerRadius = cardCorner
                    )
                } else {
                    Modifier
                }
            )
            .clickable(
                interactionSource = interactionSource,
                indication = androidx.compose.material3.ripple(color = c.accent.copy(alpha = 0.2f)),
                onClick = onClick
            )
            .padding(horizontal = 12.dp, vertical = 9.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = "Usage Statistics, App activity and performance"
            }
            .testTag("settings_usage_statistics_button"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(c.accent.copy(alpha = if (c.isDark) 0.22f else 0.14f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = androidx.compose.material.icons.Icons.Rounded.BarChart,
                contentDescription = null,
                tint = c.accent,
                modifier = Modifier.size(16.dp)
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Usage Statistics",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = c.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "App activity & performance",
                fontSize = 11.sp,
                color = c.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = "Open Usage Statistics",
            tint = c.accent,
            modifier = Modifier.size(18.dp)
        )
    }
}

private fun matchesSearch(text: String, query: String): Boolean {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return true
    val tokens = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
    return tokens.all { token -> text.contains(token, ignoreCase = true) }
}

private fun buildSearchMatchHint(
    destination: SettingsDestination,
    categoryTitle: String?,
    query: String
): String? {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return categoryTitle
    val tokens = trimmed.split(Regex("\\s+")).filter { it.isNotEmpty() }
    val keywords = destination.searchKeywords.split(Regex("\\s+")).filter { it.isNotEmpty() }
    val matchedKeyword = keywords.firstOrNull { kw ->
        tokens.any { token -> kw.contains(token, ignoreCase = true) } &&
            !destination.title.contains(kw, ignoreCase = true) &&
            (categoryTitle == null || !categoryTitle.contains(kw, ignoreCase = true))
    }
    return when {
        categoryTitle != null && matchedKeyword != null -> "$categoryTitle · $matchedKeyword"
        categoryTitle != null -> categoryTitle
        else -> matchedKeyword
    }
}

private fun buildHighlightedText(
    text: String,
    query: String,
    highlightColor: Color,
    highlightBgColor: Color
): AnnotatedString {
    val trimmed = query.trim()
    if (trimmed.isEmpty() || text.isEmpty()) return AnnotatedString(text)
    val tokens = trimmed.split(Regex("\\s+"))
        .filter { it.isNotEmpty() }
        .distinctBy { it.lowercase() }
        .sortedByDescending { it.length }
    if (tokens.isEmpty()) return AnnotatedString(text)

    val matched = BooleanArray(text.length)
    val lowerText = text.lowercase()
    tokens.forEach { token ->
        val lowerToken = token.lowercase()
        var startIndex = 0
        while (startIndex < lowerText.length) {
            val found = lowerText.indexOf(lowerToken, startIndex)
            if (found < 0) break
            for (i in found until (found + lowerToken.length).coerceAtMost(text.length)) {
                matched[i] = true
            }
            startIndex = found + lowerToken.length
        }
    }

    return buildAnnotatedString {
        var i = 0
        while (i < text.length) {
            val isMatch = matched[i]
            var j = i + 1
            while (j < text.length && matched[j] == isMatch) j++
            if (isMatch) {
                withStyle(
                    SpanStyle(
                        color = highlightColor,
                        background = highlightBgColor,
                        fontWeight = FontWeight.SemiBold
                    )
                ) {
                    append(text.substring(i, j))
                }
            } else {
                append(text.substring(i, j))
            }
            i = j
        }
    }
}

