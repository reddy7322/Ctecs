package com.example.ui.dialogs

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.geo.KmzCalibrationEngine
import com.example.model.CalibrationComparisonScope
import com.example.model.CalibrationDynamicStatus
import com.example.model.CalibrationValidationOutcome
import com.example.model.CalibrationVerificationStatus
import com.example.model.Chainage
import com.example.model.ChainageComparisonRow
import com.example.model.ChainageMatchResult
import com.example.model.ChainageSource
import com.example.model.CumulativeExportFormat
import com.example.model.CumulativeExportUiState
import com.example.model.GeoPoint
import com.example.model.KmzCalibrationCoverageStatus
import com.example.model.KmzCalibrationRecordStatus
import com.example.model.KmzCalibrationSuggestion
import com.example.model.KmzCalibrationSuggestionStatus
import com.example.model.KmzManualCalibration
import com.example.model.MatchConfidence
import com.example.model.RouteData
import com.example.model.SmartCalibrationNavSummary
import com.example.model.SmartRefreshStage
import com.example.model.SmartRefreshStatus
import com.example.ui.MainViewModel
import com.example.ui.ToastType
import com.example.ui.calibration.SmartAnimatedAlignmentTrack
import com.example.ui.calibration.SmartCalibrationColors
import com.example.ui.components.AnimatedRefreshIcon
import com.example.ui.components.rememberRefreshHapticAction
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.SmartFadeDivider
import com.example.ui.theme.ctecsBorderlessInputColors
import com.example.ui.theme.rememberDialogColors
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToLong

/**
 * Minimalist KMZ/KML Chainage Calibration Dialog.
 *
 * Features:
 * - AMOLED black minimalist fieldwork UI with CTECS blue accent (dark & light theme support)
 * - Live GPS status, Original & Corrected chainage, and ±2.5 km (5 km total) animated range bar
 * - Flat 2D schematic alignment line map with 1 km stones, 500 m ticks, and vehicle arrow
 * - Scrollable Before/After 500 m chainage comparison list (±2.5 KM / Custom / Full Alignment)
 * - Non-destructive cumulative KMZ & KML export via Android SAF with round-trip verification
 * - Native Android haptic feedback & smooth animations on manual refresh
 */
@Composable
fun ChainageManagementDialog(
    viewModel: MainViewModel,
    matchResult: ChainageMatchResult,
    activeRoute: RouteData?,
    currentGpsPoint: GeoPoint?,
    currentGpsAccuracy: Float,
    activeCalibration: KmzManualCalibration?,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val isImportingRoute by viewModel.isImportingRoute.collectAsStateWithLifecycle()
    val routeImportStatus by viewModel.routeImportStatus.collectAsStateWithLifecycle()
    val routeImportError by viewModel.routeImportError.collectAsStateWithLifecycle()
    val calibrationList by viewModel.routeKmzCalibrationsList.collectAsStateWithLifecycle()
    val calibrationSuggestion by viewModel.calibrationSuggestionState.collectAsStateWithLifecycle()
    val locationState by viewModel.locationState.collectAsStateWithLifecycle()
    val projectProfile by viewModel.projectProfile.collectAsStateWithLifecycle()
    val smartRefreshStatus by viewModel.smartRefreshStatus.collectAsStateWithLifecycle()
    val pendingImportedReviews by viewModel.pendingImportedCalibrationReviews.collectAsStateWithLifecycle()
    val smartCalibrationNavSummary by viewModel.smartCalibrationNavSummary.collectAsStateWithLifecycle()
    val cumulativeExportState by viewModel.cumulativeExportState.collectAsStateWithLifecycle()

    val safLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val fileName = resolveDisplayFileName(context, uri) ?: "imported_route.kmz"
            viewModel.importRoute(uri, fileName)
        }
    }

    val exportCumulativeKmzLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(CumulativeExportFormat.KMZ.mimeType)
    ) { uri: Uri? ->
        if (uri != null) {
            val displayDest = resolveDisplayFileName(context, uri)
            viewModel.exportCumulativeRouteToUri(
                uri = uri,
                format = CumulativeExportFormat.KMZ,
                displayDestinationName = displayDest
            )
        }
    }

    val exportCumulativeKmlLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument(CumulativeExportFormat.KML.mimeType)
    ) { uri: Uri? ->
        if (uri != null) {
            val displayDest = resolveDisplayFileName(context, uri)
            viewModel.exportCumulativeRouteToUri(
                uri = uri,
                format = CumulativeExportFormat.KML,
                displayDestinationName = displayDest
            )
        }
    }

    fun suggestedCumulativeExportFileName(format: CumulativeExportFormat): String {
        val rawBase = activeRoute?.fileName?.ifBlank { activeRoute.name } ?: "ctecs_route"
        val stem = rawBase.replace(Regex("\\.(kmz|kml)$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('_')
            .ifBlank { "ctecs_route" }
        val cleanStem = stem.removeSuffix("_cumulative_calibrated")
        return "${cleanStem}_cumulative_calibrated.${format.extension}"
    }

    KmzCalibrationDialogContent(
        matchResult = matchResult,
        activeRoute = activeRoute,
        currentGpsPoint = currentGpsPoint,
        currentGpsAccuracy = currentGpsAccuracy,
        activeCalibration = activeCalibration,
        calibrationList = calibrationList,
        calibrationSuggestion = calibrationSuggestion,
        currentSpeedMps = locationState.speed,
        isImportingRoute = isImportingRoute,
        routeImportStatus = routeImportStatus,
        routeImportError = routeImportError,
        defaultProjectId = projectProfile.projectId.ifBlank { projectProfile.highwayId },
        defaultHighwayId = projectProfile.highwayId,
        defaultLaneOrDirection = listOf(projectProfile.roadSide.name, projectProfile.lane)
            .filter { it.isNotBlank() && !it.equals("NONE", ignoreCase = true) }
            .joinToString(" "),
        smartRefreshStatus = smartRefreshStatus,
        pendingImportedReviews = pendingImportedReviews,
        smartCalibrationNavSummary = smartCalibrationNavSummary,
        cumulativeExportState = cumulativeExportState,
        onSelectAlignment = { alignId -> viewModel.selectAlignment(alignId) },
        onImportKmzClick = {
            safLauncher.launch(
                arrayOf(
                    "application/vnd.google-earth.kmz",
                    "application/vnd.google-earth.kml+xml",
                    "application/zip",
                    "application/octet-stream",
                    "*/*"
                )
            )
        },
        onCaptureGpsClick = { viewModel.refreshLocation() },
        onForceRefreshAll = { viewModel.forceRefreshAll(sourceTag = "calibration_dialog") },
        onAppendAllToKmlKmz = { viewModel.appendCalibrationsToActiveKmlKmz() },
        onExportCalibratedRouteClick = {
            exportCumulativeKmzLauncher.launch(suggestedCumulativeExportFileName(CumulativeExportFormat.KMZ))
        },
        onExportCumulativeKmz = {
            exportCumulativeKmzLauncher.launch(suggestedCumulativeExportFileName(CumulativeExportFormat.KMZ))
        },
        onExportCumulativeKml = {
            exportCumulativeKmlLauncher.launch(suggestedCumulativeExportFileName(CumulativeExportFormat.KML))
        },
        onApprovePendingReview = { cal -> viewModel.approvePendingImportedCalibration(cal) },
        onDismissPendingReview = { calId -> viewModel.dismissPendingImportedCalibration(calId) },
        onApplyCalibration = { refText, origMetres, gpsPt, alignId ->
            viewModel.applyManualKmzCalibration(
                manualReferenceInput = refText,
                originalKmzMetresOverride = origMetres,
                gpsPointOverride = gpsPt,
                alignmentIdOverride = alignId
            )
        },
        onApplySmartCalibration = { refText, origMetres, gpsPt, alignId, calCode, _, _, laneDir, startM, endM, isManAdj, manFields, appendToFile ->
            viewModel.applyManualKmzCalibration(
                manualReferenceInput = refText,
                originalKmzMetresOverride = origMetres,
                gpsPointOverride = gpsPt,
                alignmentIdOverride = alignId,
                calibrationCodeOverride = calCode,
                laneOrDirectionOverride = laneDir,
                startChainageMetresOverride = startM,
                endChainageMetresOverride = endM,
                isManuallyAdjusted = isManAdj,
                manuallyAdjustedFields = manFields,
                appendToProjectKmlKmz = appendToFile
            )
        },
        onApplyCalibrationWithResult = { refText, origMetres, gpsPt, alignId, calCode, _, _, laneDir, startM, endM, isManAdj, manFields, appendToFile ->
            viewModel.applyManualKmzCalibrationAndAwait(
                manualReferenceInput = refText,
                originalKmzMetresOverride = origMetres,
                gpsPointOverride = gpsPt,
                alignmentIdOverride = alignId,
                calibrationCodeOverride = calCode,
                laneOrDirectionOverride = laneDir,
                startChainageMetresOverride = startM,
                endChainageMetresOverride = endM,
                isManuallyAdjusted = isManAdj,
                manuallyAdjustedFields = manFields,
                appendToProjectKmlKmz = appendToFile
            )
        },
        onCalibrationAppliedSuccess = { result ->
            viewModel.showStatusToast(
                title = result.title,
                subtitle = result.details,
                type = ToastType.SUCCESS
            )
        },
        onEditCalibration = { calId, newManualRef, newOrigRef, newGpsPt ->
            viewModel.editManualKmzCalibration(
                calibrationId = calId,
                newManualReferenceInput = newManualRef,
                newOriginalKmzInput = newOrigRef,
                newGpsPointOverride = newGpsPt,
                newGpsAccuracyOverride = currentGpsAccuracy
            )
        },
        onDeleteCalibration = { calId ->
            viewModel.deleteManualKmzCalibration(calibrationId = calId, removeFromProjectKmlKmz = true)
        },
        onDeleteCalibrationWithFileOption = { calId, removeFromFile ->
            viewModel.deleteManualKmzCalibration(calibrationId = calId, removeFromProjectKmlKmz = removeFromFile)
        },
        onToggleCalibrationEnabled = { calId, enabled ->
            viewModel.toggleCalibrationEnabled(calibrationId = calId, enabled = enabled)
        },
        onResetCalibration = { alignId ->
            viewModel.resetManualKmzCalibration(alignmentIdOverride = alignId)
        },
        onDismiss = onDismiss
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KmzCalibrationDialogContent(
    matchResult: ChainageMatchResult,
    activeRoute: RouteData?,
    currentGpsPoint: GeoPoint?,
    currentGpsAccuracy: Float,
    activeCalibration: KmzManualCalibration?,
    calibrationList: List<KmzManualCalibration> = emptyList(),
    calibrationSuggestion: KmzCalibrationSuggestion? = null,
    currentSpeedMps: Float? = null,
    isImportingRoute: Boolean = false,
    routeImportStatus: String? = null,
    routeImportError: String? = null,
    defaultProjectId: String = "",
    defaultHighwayId: String = "",
    defaultLaneOrDirection: String = "",
    smartRefreshStatus: SmartRefreshStatus = SmartRefreshStatus(),
    pendingImportedReviews: List<Pair<KmzManualCalibration, CalibrationValidationOutcome>> = emptyList(),
    smartCalibrationNavSummary: SmartCalibrationNavSummary? = null,
    cumulativeExportState: CumulativeExportUiState = CumulativeExportUiState(),
    onSelectAlignment: (String?) -> Unit = {},
    onImportKmzClick: () -> Unit = {},
    onCaptureGpsClick: () -> Unit = {},
    onForceRefreshAll: () -> Unit = {},
    onAppendAllToKmlKmz: () -> Unit = {},
    onExportCalibratedRouteClick: () -> Unit = {},
    onExportCumulativeKmz: (() -> Unit)? = null,
    onExportCumulativeKml: (() -> Unit)? = null,
    onApprovePendingReview: (KmzManualCalibration) -> Unit = {},
    onDismissPendingReview: (String) -> Unit = {},
    onApplyCalibration: (
        manualReferenceInput: String,
        originalKmzMetres: Long?,
        gpsPoint: GeoPoint?,
        alignmentId: String?
    ) -> Unit,
    onApplySmartCalibration: ((
        manualReferenceInput: String,
        originalKmzMetres: Long?,
        gpsPoint: GeoPoint?,
        alignmentId: String?,
        calibrationCode: String?,
        projectId: String,
        highwayId: String,
        laneOrDirection: String,
        startChainageMetres: Long?,
        endChainageMetres: Long?,
        isManuallyAdjusted: Boolean,
        manuallyAdjustedFields: Set<String>,
        appendToKmlKmz: Boolean
    ) -> Unit)? = null,
    onApplyCalibrationWithResult: (suspend (
        manualReferenceInput: String,
        originalKmzMetres: Long?,
        gpsPoint: GeoPoint?,
        alignmentId: String?,
        calibrationCode: String?,
        projectId: String,
        highwayId: String,
        laneOrDirection: String,
        startChainageMetres: Long?,
        endChainageMetres: Long?,
        isManuallyAdjusted: Boolean,
        manuallyAdjustedFields: Set<String>,
        appendToKmlKmz: Boolean
    ) -> MainViewModel.KmzCalibrationApplyResult)? = null,
    onCalibrationAppliedSuccess: ((MainViewModel.KmzCalibrationApplyResult.Success) -> Unit)? = null,
    onEditCalibration: (
        calibrationId: String,
        newManualReferenceInput: String,
        newOriginalKmzInput: String?,
        newGpsPoint: GeoPoint?
    ) -> Unit = { _, _, _, _ -> },
    onDeleteCalibration: (calibrationId: String) -> Unit = {},
    onDeleteCalibrationWithFileOption: ((calibrationId: String, removeFromKmlKmz: Boolean) -> Unit)? = null,
    onToggleCalibrationEnabled: ((calibrationId: String, enabled: Boolean) -> Unit)? = null,
    onResetCalibration: (alignmentId: String?) -> Unit,
    onDismiss: () -> Unit
) {
    val c = CtecsTheme.colors
    val dialogColors = rememberDialogColors()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val coroutineScope = rememberCoroutineScope()
    var isApplyingCalibration by remember { mutableStateOf(false) }
    var applyErrorMessage by remember { mutableStateOf<String?>(null) }

    // AMOLED true black in dark mode; clean light surface in light mode
    val modalBgColor = if (c.isDark) Color(0xFF000000) else dialogColors.containerColor
    val cardBgColor = if (c.isDark) Color(0xFF090B0E) else c.secondarySurface
    val hairlineBorder = if (c.isDark) Color(0xFF1F2630) else c.subtleSeparator

    val activeLaneForEval: String? = remember(matchResult.smartDirectionState, matchResult.detectedSide, defaultLaneOrDirection) {
        val smartDir = matchResult.smartDirectionState
        if (smartDir != null) {
            smartDir.confirmedBinarySide
                ?: defaultLaneOrDirection.takeIf { it.isNotBlank() }
        } else {
            matchResult.detectedSide.takeIf { it.equals("LHS", ignoreCase = true) || it.equals("RHS", ignoreCase = true) }
                ?: defaultLaneOrDirection.takeIf { it.isNotBlank() }
        }
    }

    val effectiveAlignment = remember(activeRoute, matchResult.matchedAlignmentId) {
        activeRoute?.let {
            KmzCalibrationEngine.resolveEffectiveAlignment(
                routeData = it,
                alignmentId = matchResult.matchedAlignmentId.takeIf { id ->
                    id.isNotBlank() && !id.equals(KmzCalibrationEngine.MARKER_CORRIDOR_ALIGNMENT_ID, ignoreCase = true)
                }
            )
        }
    }

    val effectiveCalibrationList = remember(calibrationList, activeCalibration) {
        if (calibrationList.isNotEmpty()) {
            calibrationList
        } else if (activeCalibration != null) {
            listOf(activeCalibration)
        } else {
            emptyList()
        }
    }

    val calibrationMapForEval = remember(effectiveCalibrationList) {
        effectiveCalibrationList.associateBy { KmzCalibrationEngine.recordStorageKey(it) }
    }

    var manualRefInput by rememberSaveable(activeRoute?.id, effectiveAlignment?.id) {
        mutableStateOf(activeCalibration?.manualReferenceChainage?.format().orEmpty())
    }
    val nextAutoCode = remember(effectiveCalibrationList) {
        KmzCalibrationEngine.generateNextCalibrationCode(effectiveCalibrationList)
    }
    var calibrationCodeInput by rememberSaveable(activeRoute?.id, effectiveAlignment?.id) {
        mutableStateOf(activeCalibration?.displayCode ?: nextAutoCode)
    }
    var startChainageInput by rememberSaveable(activeRoute?.id, effectiveAlignment?.id) {
        mutableStateOf(activeCalibration?.startChainage?.format().orEmpty())
    }
    var endChainageInput by rememberSaveable(activeRoute?.id, effectiveAlignment?.id) {
        mutableStateOf(activeCalibration?.endChainage?.format().orEmpty())
    }
    var projectFieldInput by rememberSaveable(activeRoute?.id, defaultProjectId) {
        mutableStateOf(activeCalibration?.projectId?.ifBlank { defaultProjectId } ?: defaultProjectId)
    }
    var laneFieldInput by rememberSaveable(activeRoute?.id, defaultLaneOrDirection) {
        mutableStateOf(activeCalibration?.laneOrDirection?.ifBlank { defaultLaneOrDirection } ?: defaultLaneOrDirection)
    }
    val hasVerifiedLiveGps = currentGpsPoint != null && currentGpsAccuracy in 0.01f..25f
    var gpsLatInput by rememberSaveable(activeRoute?.id, effectiveAlignment?.id) {
        mutableStateOf(if (hasVerifiedLiveGps) String.format(Locale.US, "%.6f", currentGpsPoint!!.latitude) else "")
    }
    var gpsLngInput by rememberSaveable(activeRoute?.id, effectiveAlignment?.id) {
        mutableStateOf(if (hasVerifiedLiveGps) String.format(Locale.US, "%.6f", currentGpsPoint!!.longitude) else "")
    }
    var manuallyEditedFields by remember(activeRoute?.id, effectiveAlignment?.id) {
        mutableStateOf<Set<String>>(emptySet())
    }
    var appendToKmlKmzChecked by rememberSaveable(activeRoute?.id) {
        mutableStateOf(true)
    }
    var showAdvancedAutoFields by rememberSaveable(activeRoute?.id) {
        mutableStateOf(false)
    }
    var gpsSnapshotStatus by remember(activeRoute?.id, effectiveAlignment?.id) {
        mutableStateOf<String?>(null)
    }

    // Before/After 500 m comparison state
    var comparisonScope by rememberSaveable(activeRoute?.id, effectiveAlignment?.id) {
        mutableStateOf(CalibrationComparisonScope.ACTIVE_RANGE)
    }
    var customCompareStartInput by rememberSaveable(activeRoute?.id, effectiveAlignment?.id) {
        mutableStateOf("")
    }
    var customCompareEndInput by rememberSaveable(activeRoute?.id, effectiveAlignment?.id) {
        mutableStateOf("")
    }

    // Last chosen cumulative export format for one-tap "Save Cumulative" shortcut
    var preferredExportFormat by rememberSaveable {
        mutableStateOf(CumulativeExportFormat.KMZ)
    }

    var calibrationToEdit by remember { mutableStateOf<KmzManualCalibration?>(null) }
    var calibrationToDelete by remember { mutableStateOf<KmzManualCalibration?>(null) }

    val liveAlignmentSync = remember(
        activeRoute,
        matchResult,
        currentGpsPoint,
        currentGpsAccuracy,
        calibrationMapForEval,
        activeLaneForEval,
        defaultProjectId,
        smartCalibrationNavSummary?.activeCalibration?.id
    ) {
        KmzCalibrationEngine.resolveLiveCalibrationAlignmentState(
            routeData = activeRoute,
            matchResult = matchResult,
            currentGpsPoint = currentGpsPoint,
            currentGpsAccuracy = currentGpsAccuracy,
            calibrations = calibrationMapForEval,
            activeLaneOrDirection = activeLaneForEval,
            activeProjectId = defaultProjectId.takeIf { it.isNotBlank() },
            previousActiveCalibrationId = smartCalibrationNavSummary?.activeCalibration?.id
        )
    }

    val geometryAlignment = liveAlignmentSync.geometryAlignment
    val liveRawKmzMillimetres: Long? = liveAlignmentSync.currentOriginalKmzMillimetres
    val liveRawKmzChainage: Chainage? = remember(liveRawKmzMillimetres) {
        liveRawKmzMillimetres?.let { Chainage.fromMillimetres(it) }
    }

    val (parsedManualRefMm, parseError) = remember(manualRefInput) {
        if (manualRefInput.isBlank()) null to null
        else KmzCalibrationEngine.parseManualReferenceChainageMillimetres(manualRefInput)
    }
    val parsedManualRef: Chainage? = remember(parsedManualRefMm) {
        parsedManualRefMm?.let { Chainage.fromMillimetres(it) }
    }

    // Auto-update Start (-2.5 km) and End (+2.5 km) when Reference changes, unless manually edited
    LaunchedEffect(parsedManualRefMm, manuallyEditedFields) {
        val refMm = parsedManualRefMm ?: return@LaunchedEffect
        if ("startChainage" !in manuallyEditedFields) {
            startChainageInput = Chainage.formatStandardFromMillimetres((refMm - 2_500_000L).coerceAtLeast(0L))
        }
        if ("endChainage" !in manuallyEditedFields) {
            endChainageInput = Chainage.formatStandardFromMillimetres(refMm + 2_500_000L)
        }
    }

    // Auto-update verified GPS coordinates when live GPS updates, unless manually edited
    LaunchedEffect(currentGpsPoint?.latitude, currentGpsPoint?.longitude, currentGpsAccuracy, manuallyEditedFields) {
        if (currentGpsPoint != null && currentGpsAccuracy in 0.01f..25f && "gpsCoordinates" !in manuallyEditedFields) {
            gpsLatInput = String.format(Locale.US, "%.6f", currentGpsPoint.latitude)
            gpsLngInput = String.format(Locale.US, "%.6f", currentGpsPoint.longitude)
        }
    }

    val (parsedStartChMm, startChError) = remember(startChainageInput) {
        if (startChainageInput.isBlank()) null to null
        else KmzCalibrationEngine.parseManualReferenceChainageMillimetres(startChainageInput)
    }
    val parsedStartCh: Chainage? = remember(parsedStartChMm) {
        parsedStartChMm?.let { Chainage.fromMillimetres(it) }
    }
    val (parsedEndChMm, endChError) = remember(endChainageInput) {
        if (endChainageInput.isBlank()) null to null
        else KmzCalibrationEngine.parseManualReferenceChainageMillimetres(endChainageInput)
    }
    val parsedEndCh: Chainage? = remember(parsedEndChMm) {
        parsedEndChMm?.let { Chainage.fromMillimetres(it) }
    }
    val rangeOrderError = remember(parsedStartChMm, parsedEndChMm, parsedManualRefMm) {
        when {
            parsedStartChMm != null && parsedEndChMm != null && parsedEndChMm <= parsedStartChMm ->
                "End must exceed Start"
            parsedStartChMm != null && parsedManualRefMm != null && parsedStartChMm > parsedManualRefMm ->
                "Start cannot exceed Reference"
            parsedEndChMm != null && parsedManualRefMm != null && parsedEndChMm < parsedManualRefMm ->
                "End cannot be below Reference"
            else -> null
        }
    }
    val parsedManualGpsPoint: GeoPoint? = remember(gpsLatInput, gpsLngInput, currentGpsPoint, manuallyEditedFields) {
        if ("gpsCoordinates" in manuallyEditedFields) {
            val lat = gpsLatInput.trim().toDoubleOrNull()
            val lng = gpsLngInput.trim().toDoubleOrNull()
            if (lat != null && lng != null && lat in -90.0..90.0 && lng in -180.0..180.0) {
                GeoPoint(lat, lng)
            } else null
        } else {
            currentGpsPoint
        }
    }
    val isManuallyAdjusted = manuallyEditedFields.isNotEmpty()

    val resolvedGpsAlignmentPosition = remember(
        activeRoute?.id,
        geometryAlignment?.id,
        currentGpsPoint,
        currentGpsAccuracy,
        liveAlignmentSync.isGpsStaleOrUnavailable
    ) {
        if (activeRoute != null && currentGpsPoint != null && !liveAlignmentSync.isGpsStaleOrUnavailable && geometryAlignment != null) {
            KmzCalibrationEngine.resolveAlignmentPositionFromGps(
                routeData = activeRoute,
                alignment = geometryAlignment,
                gpsPoint = currentGpsPoint,
                gpsAccuracy = currentGpsAccuracy
            )
        } else null
    }

    val effectiveDistanceAlongForEval: Double? = liveAlignmentSync.distanceAlongGeometryMetres
    val liveEval = liveAlignmentSync.liveEvaluation

    val effectiveSuggestion = remember(
        calibrationSuggestion,
        activeRoute,
        matchResult,
        currentGpsPoint,
        currentGpsAccuracy,
        calibrationMapForEval
    ) {
        calibrationSuggestion ?: KmzCalibrationEngine.evaluateCalibrationSuggestion(
            routeData = activeRoute,
            matchResult = matchResult,
            gpsPoint = currentGpsPoint,
            gpsAccuracyMetres = currentGpsAccuracy,
            calibrations = calibrationMapForEval,
            stableSampleCount = KmzCalibrationEngine.DEFAULT_REQUIRED_STABLE_SAMPLES
        )
    }

    val resolvedActiveCal = liveEval?.calibration ?: activeCalibration

    val isEditingNewManualRef = remember(parsedManualRefMm, resolvedActiveCal, activeCalibration) {
        parsedManualRefMm != null &&
            parsedManualRefMm != resolvedActiveCal?.manualReferenceMillimetres &&
            parsedManualRefMm != activeCalibration?.manualReferenceMillimetres
    }

    val previewOffsetMillimetres: Long? = remember(isEditingNewManualRef, parsedManualRefMm, liveRawKmzMillimetres, resolvedActiveCal, liveEval) {
        when {
            isEditingNewManualRef && parsedManualRefMm != null && liveRawKmzMillimetres != null ->
                parsedManualRefMm - liveRawKmzMillimetres
            liveEval != null ->
                if (liveEval.isCalibratedOutputActive) {
                    liveEval.outputChainageMillimetres - liveEval.rawKmzChainageMillimetres
                } else {
                    0L
                }
            resolvedActiveCal != null -> resolvedActiveCal.offsetMillimetres
            parsedManualRefMm != null && liveRawKmzMillimetres != null ->
                parsedManualRefMm - liveRawKmzMillimetres
            else -> null
        }
    }

    val previewCorrectedMillimetres: Long? = remember(isEditingNewManualRef, parsedManualRefMm, liveRawKmzMillimetres, previewOffsetMillimetres, liveEval) {
        when {
            isEditingNewManualRef && parsedManualRefMm != null && liveRawKmzMillimetres != null ->
                parsedManualRefMm
            liveEval != null -> liveEval.outputChainageMillimetres
            liveRawKmzMillimetres != null && previewOffsetMillimetres != null ->
                liveRawKmzMillimetres + previewOffsetMillimetres
            else -> liveRawKmzMillimetres
        }
    }

    val previewOffsetMetres: Long? = previewOffsetMillimetres?.let { Chainage.millimetresToRoundedMetres(it) }
    val previewCorrectedChainage: Chainage? = previewCorrectedMillimetres?.let { Chainage.fromMillimetres(it) }

    val coverageStatus: KmzCalibrationCoverageStatus = remember(
        liveEval,
        activeCalibration,
        currentGpsPoint,
        activeRoute,
        liveAlignmentSync.isGpsStaleOrUnavailable
    ) {
        when {
            liveAlignmentSync.isGpsStaleOrUnavailable -> KmzCalibrationCoverageStatus.GPS_UNAVAILABLE
            liveEval != null -> liveEval.status
            activeCalibration != null -> KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE
            else -> KmzCalibrationCoverageStatus.NOT_CALIBRATED
        }
    }

    val statusColor = when (coverageStatus) {
        KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE -> c.success
        KmzCalibrationCoverageStatus.OUTSIDE_2KM_RANGE,
        KmzCalibrationCoverageStatus.ALIGNMENT_MISMATCH,
        KmzCalibrationCoverageStatus.GPS_UNAVAILABLE -> c.warning
        KmzCalibrationCoverageStatus.NOT_CALIBRATED -> dialogColors.textSecondaryColor
    }

    val dynamicStatus = if (liveAlignmentSync.isGpsStaleOrUnavailable) {
        CalibrationDynamicStatus.WAITING_FOR_GPS
    } else {
        liveEval?.dynamicStatus
            ?: smartCalibrationNavSummary?.dynamicStatus
            ?: when (coverageStatus) {
                KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE -> CalibrationDynamicStatus.WITHIN_RANGE
                KmzCalibrationCoverageStatus.OUTSIDE_2KM_RANGE -> CalibrationDynamicStatus.OUTSIDE_VERIFIED_RANGE
                KmzCalibrationCoverageStatus.GPS_UNAVAILABLE -> CalibrationDynamicStatus.WAITING_FOR_GPS
                KmzCalibrationCoverageStatus.NOT_CALIBRATED ->
                    if (liveRawKmzChainage != null) CalibrationDynamicStatus.MATCHED else CalibrationDynamicStatus.WAITING_FOR_GPS
                KmzCalibrationCoverageStatus.ALIGNMENT_MISMATCH -> CalibrationDynamicStatus.OUTSIDE_VERIFIED_RANGE
            }
    }

    val dynamicStatusLabel = when (dynamicStatus) {
        CalibrationDynamicStatus.OUTSIDE_VERIFIED_RANGE -> "OUTSIDE RANGE"
        else -> dynamicStatus.label
    }

    val dynamicStatusColor = when (dynamicStatus) {
        CalibrationDynamicStatus.WITHIN_RANGE,
        CalibrationDynamicStatus.NEXT_RANGE_ACTIVE -> c.success
        CalibrationDynamicStatus.APPROACHING_NEXT_RANGE -> c.accent
        CalibrationDynamicStatus.OUTSIDE_VERIFIED_RANGE,
        CalibrationDynamicStatus.WAITING_FOR_GPS -> c.warning
        CalibrationDynamicStatus.MATCHED -> dialogColors.textSecondaryColor
    }

    val nextAvailableCal = liveEval?.nextAvailableCalibration
        ?: smartCalibrationNavSummary?.nextCalibration

    val canApply = activeRoute != null &&
        liveRawKmzChainage != null &&
        parsedManualRef != null &&
        parseError == null &&
        startChError == null &&
        endChError == null &&
        rangeOrderError == null

    // Live unsaved preview calibration for instant before/after table feedback before Apply
    val livePreviewCalibration = remember(
        isEditingNewManualRef,
        manuallyEditedFields,
        parsedManualRefMm,
        parsedManualRef,
        liveRawKmzMillimetres,
        liveRawKmzChainage,
        effectiveDistanceAlongForEval,
        activeRoute?.id,
        effectiveAlignment?.id,
        parsedStartCh,
        parsedEndCh,
        calibrationCodeInput,
        activeCalibration
    ) {
        val isEditingCustomBounds = ("startChainage" in manuallyEditedFields || "endChainage" in manuallyEditedFields) &&
            (parsedStartCh != null || parsedEndCh != null)
        if (parsedManualRef != null &&
            parsedManualRefMm != null &&
            liveRawKmzChainage != null &&
            liveRawKmzMillimetres != null &&
            activeRoute != null &&
            effectiveAlignment != null &&
            (activeCalibration == null || isEditingNewManualRef || isEditingCustomBounds)
        ) {
            val anchorDist = effectiveDistanceAlongForEval ?: KmzCalibrationEngine.resolveAlignmentPositionForOriginalChainageMillimetres(
                routeData = activeRoute,
                originalKmzMillimetres = liveRawKmzMillimetres,
                targetAlignment = effectiveAlignment
            ).distanceAlongAlignmentMetres
            val rawStartM = (parsedStartCh?.metres ?: (parsedManualRef.metres - 2500L)).coerceAtLeast(0L)
            val rawEndM = (parsedEndCh?.metres ?: (parsedManualRef.metres + 2500L)).coerceAtLeast(0L)
            val normStartM = minOf(rawStartM, rawEndM)
            val normEndM = maxOf(rawStartM, rawEndM)
            val beforeM = (parsedManualRef.metres - normStartM).coerceAtLeast(0L).toDouble()
            val afterM = (normEndM - parsedManualRef.metres).coerceAtLeast(0L).toDouble()
            KmzManualCalibration(
                id = "preview_cal",
                calibrationCode = calibrationCodeInput.trim().ifBlank { "PREVIEW" },
                routeId = activeRoute.id,
                routeFileName = activeRoute.fileName,
                alignmentId = effectiveAlignment.id,
                alignmentName = effectiveAlignment.name,
                originalKmzMetres = liveRawKmzChainage.metres,
                manualReferenceMetres = parsedManualRef.metres,
                coverageRadiusMetres = maxOf(beforeM, afterM).coerceAtLeast(1.0),
                coverageBeforeMetres = beforeM,
                coverageAfterMetres = afterM,
                startChainageMetres = normStartM,
                endChainageMetres = normEndM,
                anchorDistanceAlongMetres = anchorDist,
                verificationStatus = CalibrationVerificationStatus.VERIFIED,
                isEnabled = true,
                originalKmzMillimetres = liveRawKmzMillimetres,
                manualReferenceMillimetres = parsedManualRefMm
            )
        } else {
            null
        }
    }

    val parsedCustomCompareStart = remember(customCompareStartInput) {
        if (customCompareStartInput.isBlank()) null
        else KmzCalibrationEngine.parseManualReferenceChainage(customCompareStartInput).first?.metres
    }
    val parsedCustomCompareEnd = remember(customCompareEndInput) {
        if (customCompareEndInput.isBlank()) null
        else KmzCalibrationEngine.parseManualReferenceChainage(customCompareEndInput).first?.metres
    }

    // Quantize live chainage to 50 m buckets so negligible GPS jitter does not regenerate the 500 m table,
    // while calibration/range/direction/station changes refresh immediately.
    val liveOrigBucket50m = liveRawKmzChainage?.metres?.let { (it / 50L) * 50L }
    val activeCalibrationAtLivePos = liveAlignmentSync.activeCalibrationAtCurrentPosition
    val comparisonRows: List<ChainageComparisonRow> = remember(
        activeRoute?.id,
        activeRoute?.markers?.size,
        effectiveAlignment?.id,
        geometryAlignment?.id,
        matchResult.matchedAlignmentId,
        liveAlignmentSync.isGpsStaleOrUnavailable,
        calibrationMapForEval,
        liveOrigBucket50m,
        activeCalibrationAtLivePos?.id,
        resolvedActiveCal?.id,
        resolvedActiveCal?.updatedAtMs,
        resolvedActiveCal?.startChainageMetres,
        resolvedActiveCal?.endChainageMetres,
        livePreviewCalibration,
        comparisonScope,
        parsedCustomCompareStart,
        parsedCustomCompareEnd,
        activeLaneForEval,
        defaultProjectId
    ) {
        KmzCalibrationEngine.generateBeforeAfterComparisonRows(
            routeData = activeRoute,
            targetAlignment = effectiveAlignment,
            calibrations = calibrationMapForEval,
            activeCalibration = activeCalibrationAtLivePos,
            previewCalibration = livePreviewCalibration,
            scope = comparisonScope,
            customStartMetres = parsedCustomCompareStart,
            customEndMetres = parsedCustomCompareEnd,
            currentOriginalKmzMetres = liveAlignmentSync.currentOriginalKmzMetres,
            currentDistanceAlongMetres = liveAlignmentSync.distanceAlongGeometryMetres,
            activeLaneOrDirection = activeLaneForEval,
            activeProjectId = defaultProjectId.takeIf { it.isNotBlank() },
            matchedAlignmentId = if (liveAlignmentSync.isGpsStaleOrUnavailable) null else matchResult.matchedAlignmentId,
            geometryAlignmentOverride = geometryAlignment,
            isGpsUnavailableOrStale = liveAlignmentSync.isGpsStaleOrUnavailable
        )
    }

    // Native haptic-enabled manual refresh callbacks (never fired on automatic background updates)
    val triggerForceRefresh = rememberRefreshHapticAction(
        isRefreshing = smartRefreshStatus.isInProgress,
        onRefresh = onForceRefreshAll
    )
    val triggerGpsRefresh = rememberRefreshHapticAction(
        isRefreshing = false,
        onRefresh = {
            gpsSnapshotStatus = if (currentGpsPoint != null) {
                "GPS ±${currentGpsAccuracy.toInt()}m"
            } else {
                "Locating..."
            }
            onCaptureGpsClick()
        }
    )

    // Subtle lightweight GPS live pulse dot (read deferred to graphicsLayer draw phase)
    val gpsPulseTransition = rememberInfiniteTransition(label = "cal_gps_pulse")
    val gpsPulseAlphaState = gpsPulseTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1100, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "cal_gps_pulse_alpha"
    )

    LaunchedEffect(manualRefInput, startChainageInput, endChainageInput, effectiveAlignment?.id) {
        if (applyErrorMessage != null) {
            applyErrorMessage = null
        }
    }

    fun submitCalibration() {
        if (isApplyingCalibration || !canApply) return
        focusManager.clearFocus()
        keyboardController?.hide()
        val isCommonCenterline = KmzCalibrationEngine.extractCarriagewaySide(effectiveAlignment?.carriagewayType) == null
        val laneToSave = if (isCommonCenterline && "laneOrDirection" !in manuallyEditedFields) {
            ""
        } else {
            laneFieldInput.trim()
        }
        val refTrimmed = manualRefInput.trim()
        val gpsForSave = parsedManualGpsPoint ?: currentGpsPoint
        val calCode = calibrationCodeInput.trim().ifBlank { nextAutoCode }
        val projId = projectFieldInput.trim()

        if (onApplyCalibrationWithResult != null) {
            isApplyingCalibration = true
            applyErrorMessage = null
            coroutineScope.launch {
                val result = try {
                    onApplyCalibrationWithResult(
                        refTrimmed,
                        liveRawKmzChainage?.metres,
                        gpsForSave,
                        effectiveAlignment?.id,
                        calCode,
                        projId,
                        defaultHighwayId,
                        laneToSave,
                        parsedStartCh?.metres,
                        parsedEndCh?.metres,
                        isManuallyAdjusted,
                        manuallyEditedFields,
                        appendToKmlKmzChecked
                    )
                } catch (t: Throwable) {
                    MainViewModel.KmzCalibrationApplyResult.Failure(
                        t.message?.takeIf { it.isNotBlank() } ?: "Unable to apply calibration. Please try again."
                    )
                } finally {
                    isApplyingCalibration = false
                }
                when (result) {
                    is MainViewModel.KmzCalibrationApplyResult.Success -> {
                        onDismiss()
                        onCalibrationAppliedSuccess?.invoke(result)
                    }
                    is MainViewModel.KmzCalibrationApplyResult.Failure -> {
                        applyErrorMessage = result.reason
                    }
                }
            }
        } else if (onApplySmartCalibration != null) {
            onApplySmartCalibration(
                refTrimmed,
                liveRawKmzChainage?.metres,
                gpsForSave,
                effectiveAlignment?.id,
                calCode,
                projId,
                defaultHighwayId,
                laneToSave,
                parsedStartCh?.metres,
                parsedEndCh?.metres,
                isManuallyAdjusted,
                manuallyEditedFields,
                appendToKmlKmzChecked
            )
        } else {
            onApplyCalibration(
                refTrimmed,
                liveRawKmzChainage?.metres,
                gpsForSave,
                effectiveAlignment?.id
            )
        }
    }

    val configuration = LocalConfiguration.current
    val isLandscape = configuration.screenWidthDp > configuration.screenHeightDp
    val maxDialogWidth = if (isLandscape) 640.dp else 480.dp
    val maxDialogHeight = (configuration.screenHeightDp * 0.92f).dp.coerceIn(300.dp, 800.dp)

    Dialog(
        onDismissRequest = { if (!isApplyingCalibration) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = maxDialogWidth)
                .heightIn(max = maxDialogHeight)
                .padding(horizontal = 8.dp, vertical = 8.dp)
                .imePadding(),
            shape = RoundedCornerShape(16.dp),
            color = modalBgColor,
            border = BorderStroke(0.8.dp, hairlineBorder),
            tonalElevation = 0.dp,
            shadowElevation = 0.dp
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // 1. Minimal Sticky Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Tune,
                            contentDescription = null,
                            tint = c.accent,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "KMZ Calibration",
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = dialogColors.titleColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    // Compact live GPS indicator pill
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(end = 4.dp)
                    ) {
                        val gpsDotColor = when {
                            currentGpsPoint == null -> c.warning
                            currentGpsAccuracy <= 8f -> c.success
                            else -> c.accent
                        }
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .graphicsLayer {
                                    alpha = if (currentGpsPoint != null) gpsPulseAlphaState.value else 0.55f
                                }
                                .clip(CircleShape)
                                .background(gpsDotColor)
                        )
                        Text(
                            text = if (currentGpsPoint != null && currentGpsAccuracy.isFinite() && currentGpsAccuracy > 0f) {
                                String.format(Locale.US, "±%.1fm", currentGpsAccuracy)
                            } else {
                                "No GPS"
                            },
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            color = dialogColors.textSecondaryColor,
                            maxLines = 1,
                            softWrap = false
                        )
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("calibration_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close calibration dialog",
                            tint = dialogColors.textSecondaryColor,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                HorizontalDivider(thickness = 0.6.dp, color = hairlineBorder)

                // Scrollable Minimal Fieldwork Body
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    // 2. Compact File & Alignment Bar
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = cardBgColor,
                        border = BorderStroke(0.8.dp, hairlineBorder)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Route,
                                    contentDescription = null,
                                    tint = c.accent,
                                    modifier = Modifier.size(14.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = activeRoute?.name ?: "No KMZ/KML",
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = dialogColors.titleColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.testTag("calibration_alignment_name")
                                    )
                                    val subAlignText = when {
                                        activeRoute == null -> "Select KMZ/KML file"
                                        effectiveAlignment != null -> effectiveAlignment.name
                                        else -> activeRoute.fileName
                                    }
                                    Text(
                                        text = subAlignText,
                                        fontSize = 10.sp,
                                        color = dialogColors.textSecondaryColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                TextButton(
                                    onClick = onImportKmzClick,
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 30.dp)
                                        .testTag("calibration_import_kmz_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.FolderOpen,
                                        contentDescription = null,
                                        tint = c.accent,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Spacer(modifier = Modifier.width(3.dp))
                                    Text(
                                        text = if (activeRoute == null) "Import" else "Change",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = c.accent,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }

                            if (activeRoute != null && activeRoute.alignments.size > 1) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    activeRoute.alignments.forEach { align ->
                                        val selected = align.id == effectiveAlignment?.id
                                        FilterChip(
                                            selected = selected,
                                            onClick = { onSelectAlignment(align.id) },
                                            label = {
                                                Text(
                                                    text = align.name.ifBlank { align.id },
                                                    fontSize = 10.5.sp,
                                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            },
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = c.accent.copy(alpha = 0.18f),
                                                selectedLabelColor = c.accent
                                            ),
                                            modifier = Modifier.height(26.dp)
                                        )
                                    }
                                }
                            }

                            if (isImportingRoute) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.8.dp)
                                    Text(
                                        text = routeImportStatus ?: "Loading KMZ/KML...",
                                        fontSize = 10.5.sp,
                                        color = dialogColors.textSecondaryColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (!routeImportError.isNullOrBlank()) {
                                Text(
                                    text = routeImportError,
                                    fontSize = 10.5.sp,
                                    color = c.error
                                )
                            }
                        }
                    }

                    // Pending Imported Calibration Verification (compact)
                    if (pendingImportedReviews.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = SmartCalibrationColors.ReferenceOrange.copy(alpha = 0.10f),
                            border = BorderStroke(0.8.dp, SmartCalibrationColors.ReferenceOrange.copy(alpha = 0.40f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("pending_imported_calibration_review_card")
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(
                                    text = "Verify Imported (${pendingImportedReviews.size})",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = SmartCalibrationColors.ReferenceOrange
                                )
                                pendingImportedReviews.forEach { (pendingCal, outcome) ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "${pendingCal.displayCode} · ${pendingCal.formattedManualReference} · ${outcome.reason}",
                                            fontSize = 10.sp,
                                            color = dialogColors.titleColor,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        TextButton(
                                            onClick = { onApprovePendingReview(pendingCal) },
                                            contentPadding = PaddingValues(horizontal = 5.dp, vertical = 1.dp),
                                            modifier = Modifier.defaultMinSize(minHeight = 28.dp)
                                        ) {
                                            Text("Verify", color = SmartCalibrationColors.ActiveGreen, fontWeight = FontWeight.Bold, fontSize = 10.5.sp, maxLines = 1, softWrap = false)
                                        }
                                        TextButton(
                                            onClick = { onDismissPendingReview(pendingCal.id) },
                                            contentPadding = PaddingValues(horizontal = 5.dp, vertical = 1.dp),
                                            modifier = Modifier.defaultMinSize(minHeight = 28.dp)
                                        ) {
                                            Text("Ignore", color = dialogColors.textSecondaryColor, fontSize = 10.5.sp, maxLines = 1, softWrap = false)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 3. Essential Live Original & Corrected Chainage Strip
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = cardBgColor,
                        border = BorderStroke(0.8.dp, hairlineBorder)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 9.dp, vertical = 7.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                // Original KMZ chainage
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            text = "Original",
                                            fontSize = 10.sp,
                                            color = dialogColors.textSecondaryColor
                                        )
                                        Text(
                                            text = effectiveSuggestion.parallelOffset.formattedBadge,
                                            fontSize = 9.5.sp,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.SemiBold,
                                            color = c.accent,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.testTag("calibration_lateral_offset_chip")
                                        )
                                    }
                                    Text(
                                        text = liveRawKmzMillimetres?.let { Chainage.formatStandardFromMillimetres(it) } ?: "--+---",
                                        fontSize = 17.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        color = dialogColors.titleColor,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.testTag("calibration_original_chainage_text")
                                    )
                                }

                                // Corrected Live chainage with smooth animated update
                                Column(
                                    modifier = Modifier.weight(1f),
                                    horizontalAlignment = Alignment.End
                                ) {
                                    Text(
                                        text = if (liveEval?.isCalibratedOutputActive == true || parsedManualRef != null) "Corrected Live" else "Live Chainage",
                                        fontSize = 10.sp,
                                        color = if (liveEval?.isCalibratedOutputActive == true) c.accent else dialogColors.textSecondaryColor
                                    )
                                    val correctedDisplay = previewCorrectedMillimetres?.let { Chainage.formatStandardFromMillimetres(it) } ?: "--+---"
                                    AnimatedContent(
                                        targetState = correctedDisplay,
                                        transitionSpec = {
                                            fadeIn(tween(180)) togetherWith fadeOut(tween(120))
                                        },
                                        label = "corrected_chainage_anim"
                                    ) { chainageText ->
                                        Text(
                                            text = chainageText,
                                            fontSize = 17.5.sp,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.Bold,
                                            color = if (liveEval?.isCalibratedOutputActive == true || parsedManualRef != null) c.accent else dialogColors.titleColor,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.testTag("calibration_corrected_live_chainage_text")
                                        )
                                    }
                                }

                                IconButton(
                                    onClick = triggerGpsRefresh,
                                    modifier = Modifier
                                        .size(34.dp)
                                        .testTag("calibration_gps_capture_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.MyLocation,
                                        contentDescription = "Refresh GPS location",
                                        tint = c.accent,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }

                            // Ultra-compact 1-line prefill suggestion chip ONLY when eligible (no bulky card)
                            if (effectiveSuggestion.isEligible && effectiveSuggestion.originalKmzChainage != null) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("smart_calibration_suggestion_card"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = gpsSnapshotStatus ?: effectiveSuggestion.telemetryLine,
                                        fontSize = 9.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        color = dialogColors.textSecondaryColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    TextButton(
                                        onClick = {
                                            manualRefInput = effectiveSuggestion.originalKmzChainage.format()
                                        },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 1.dp),
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 26.dp)
                                            .testTag("suggestion_prefill_button")
                                    ) {
                                        Text(
                                            text = "Use ${effectiveSuggestion.originalKmzChainage.format()}",
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = c.success,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 4. Verified Reference Input + Compact Apply / Reset / Utility Actions
                    OutlinedTextField(
                        value = manualRefInput,
                        onValueChange = { manualRefInput = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("calibration_manual_reference_input"),
                        label = { Text("Verified Reference Chainage", fontSize = 11.5.sp) },
                        placeholder = { Text("e.g. 166+000", fontSize = 12.sp) },
                        singleLine = true,
                        isError = parseError != null && manualRefInput.isNotBlank(),
                        supportingText = if (parseError != null && manualRefInput.isNotBlank()) {
                            { Text(parseError, color = c.error, fontSize = 10.5.sp) }
                        } else {
                            {
                                val previewStr = if (parsedManualRef != null && liveRawKmzChainage != null && previewOffsetMillimetres != null) {
                                    val sign = Chainage.formatOffsetMetresStandard(previewOffsetMillimetres)
                                    val spanText = if (startChainageInput.isNotBlank() && endChainageInput.isNotBlank()) {
                                        "$startChainageInput–$endChainageInput"
                                    } else "±2.5 km"
                                    "Offset $sign · $spanText"
                                } else {
                                    "±2.5 km coverage (5 km total)"
                                }
                                Text(
                                    text = previewStr,
                                    fontSize = 10.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = dialogColors.textSecondaryColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("calibration_preview_corrected_chainage_text")
                                )
                            }
                        },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Text,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = { if (canApply && !isApplyingCalibration) submitCalibration() }
                        ),
                        colors = ctecsBorderlessInputColors(),
                        shape = RoundedCornerShape(10.dp)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = { submitCalibration() },
                            enabled = canApply && !isApplyingCalibration,
                            shape = RoundedCornerShape(9.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = c.accent,
                                contentColor = c.onAccent
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 38.dp)
                                .testTag("calibration_apply_button")
                        ) {
                            if (isApplyingCalibration) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                    color = c.onAccent
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Applying...",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            } else {
                                Text(
                                    text = "Apply",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                manualRefInput = ""
                                startChainageInput = ""
                                endChainageInput = ""
                                manuallyEditedFields = emptySet()
                                applyErrorMessage = null
                                onResetCalibration(effectiveAlignment?.id)
                            },
                            enabled = !isApplyingCalibration && (activeCalibration != null || effectiveCalibrationList.isNotEmpty()),
                            shape = RoundedCornerShape(9.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            border = BorderStroke(0.8.dp, hairlineBorder),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 38.dp)
                                .testTag("calibration_reset_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.RestartAlt,
                                contentDescription = "Reset calibration",
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Reset",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }

                    AnimatedVisibility(visible = !applyErrorMessage.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = c.error.copy(alpha = 0.12f),
                            border = BorderStroke(0.8.dp, c.error.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Warning,
                                    contentDescription = "Calibration error",
                                    tint = c.error,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = applyErrorMessage.orEmpty(),
                                    color = c.error,
                                    fontSize = 11.sp,
                                    lineHeight = 14.sp,
                                    modifier = Modifier.testTag("calibration_apply_error_text")
                                )
                            }
                        }
                    }

                    // Compact Secondary Row: Edit Fields + Haptic Animated Force Refresh
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = { showAdvancedAutoFields = !showAdvancedAutoFields },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 3.dp),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(
                                0.8.dp,
                                if (showAdvancedAutoFields || isManuallyAdjusted) c.accent.copy(alpha = 0.6f) else hairlineBorder
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 32.dp)
                                .testTag("calibration_toggle_editable_fields_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = null,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (showAdvancedAutoFields) "Hide Fields" else "Edit Fields",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }

                        OutlinedButton(
                            onClick = triggerForceRefresh,
                            enabled = !smartRefreshStatus.isInProgress,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 3.dp),
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(0.8.dp, hairlineBorder),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 32.dp)
                                .testTag("calibration_force_refresh_all_button")
                        ) {
                            AnimatedRefreshIcon(
                                isRefreshing = smartRefreshStatus.isInProgress,
                                tint = if (smartRefreshStatus.isInProgress) c.accent else dialogColors.titleColor,
                                size = 14.dp,
                                contentDescription = "Force refresh calibration"
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Force Refresh",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }

                    // Collapsible Editable Fields & Append Toggle
                    AnimatedVisibility(visible = showAdvancedAutoFields) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = cardBgColor,
                            border = BorderStroke(
                                0.8.dp,
                                if (isManuallyAdjusted) SmartCalibrationColors.ReferenceOrange.copy(alpha = 0.5f) else hairlineBorder
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Checkbox(
                                        checked = appendToKmlKmzChecked,
                                        onCheckedChange = { appendToKmlKmzChecked = it },
                                        modifier = Modifier
                                            .size(28.dp)
                                            .testTag("calibration_append_kml_checkbox")
                                    )
                                    Text(
                                        text = "Append to Project KML/KMZ",
                                        fontSize = 11.sp,
                                        color = dialogColors.titleColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (isManuallyAdjusted) {
                                        Text(
                                            text = "Edited",
                                            fontSize = 9.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = SmartCalibrationColors.ReferenceOrange,
                                            modifier = Modifier.testTag("calibration_manually_adjusted_badge")
                                        )
                                        TextButton(
                                            onClick = {
                                                manuallyEditedFields = emptySet()
                                                calibrationCodeInput = nextAutoCode
                                                parsedManualRefMm?.let { refMm ->
                                                    startChainageInput = Chainage.formatStandardFromMillimetres((refMm - 2_500_000L).coerceAtLeast(0L))
                                                    endChainageInput = Chainage.formatStandardFromMillimetres(refMm + 2_500_000L)
                                                }
                                                projectFieldInput = defaultProjectId
                                                laneFieldInput = defaultLaneOrDirection
                                                if (hasVerifiedLiveGps && currentGpsPoint != null) {
                                                    gpsLatInput = String.format(Locale.US, "%.6f", currentGpsPoint.latitude)
                                                    gpsLngInput = String.format(Locale.US, "%.6f", currentGpsPoint.longitude)
                                                } else {
                                                    gpsLatInput = ""
                                                    gpsLngInput = ""
                                                }
                                            },
                                            contentPadding = PaddingValues(horizontal = 5.dp, vertical = 1.dp),
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 26.dp)
                                                .testTag("calibration_reset_to_auto_button")
                                        ) {
                                            Text("Auto", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = c.accent)
                                        }
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    OutlinedTextField(
                                        value = calibrationCodeInput,
                                        onValueChange = {
                                            calibrationCodeInput = it
                                            manuallyEditedFields = manuallyEditedFields + "calibrationCode"
                                        },
                                        label = { Text("ID", fontSize = 10.5.sp) },
                                        singleLine = true,
                                        colors = ctecsBorderlessInputColors(),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier
                                            .weight(0.9f)
                                            .testTag("calibration_code_input")
                                    )
                                    OutlinedTextField(
                                        value = laneFieldInput,
                                        onValueChange = {
                                            laneFieldInput = it
                                            manuallyEditedFields = manuallyEditedFields + "laneOrDirection"
                                        },
                                        label = { Text("Lane / Side", fontSize = 10.5.sp) },
                                        singleLine = true,
                                        colors = ctecsBorderlessInputColors(),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier
                                            .weight(1.1f)
                                            .testTag("calibration_lane_input")
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    OutlinedTextField(
                                        value = startChainageInput,
                                        onValueChange = {
                                            startChainageInput = it
                                            manuallyEditedFields = manuallyEditedFields + "startChainage"
                                        },
                                        label = { Text("Start (-2.5 km)", fontSize = 10.5.sp) },
                                        singleLine = true,
                                        isError = startChError != null || rangeOrderError != null,
                                        colors = ctecsBorderlessInputColors(),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("calibration_start_chainage_input")
                                    )
                                    OutlinedTextField(
                                        value = endChainageInput,
                                        onValueChange = {
                                            endChainageInput = it
                                            manuallyEditedFields = manuallyEditedFields + "endChainage"
                                        },
                                        label = { Text("End (+2.5 km)", fontSize = 10.5.sp) },
                                        singleLine = true,
                                        isError = endChError != null || rangeOrderError != null,
                                        colors = ctecsBorderlessInputColors(),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("calibration_end_chainage_input")
                                    )
                                }

                                if (rangeOrderError != null) {
                                    Text(text = rangeOrderError, color = c.error, fontSize = 10.sp)
                                }

                                OutlinedTextField(
                                    value = projectFieldInput,
                                    onValueChange = {
                                        projectFieldInput = it
                                        manuallyEditedFields = manuallyEditedFields + "projectId"
                                    },
                                    label = { Text("Project / Highway", fontSize = 10.5.sp) },
                                    singleLine = true,
                                    colors = ctecsBorderlessInputColors(),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("calibration_project_input")
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    OutlinedTextField(
                                        value = gpsLatInput,
                                        onValueChange = {
                                            gpsLatInput = it
                                            manuallyEditedFields = manuallyEditedFields + "gpsCoordinates"
                                        },
                                        label = { Text("Lat", fontSize = 10.5.sp) },
                                        singleLine = true,
                                        colors = ctecsBorderlessInputColors(),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("calibration_gps_lat_input")
                                    )
                                    OutlinedTextField(
                                        value = gpsLngInput,
                                        onValueChange = {
                                            gpsLngInput = it
                                            manuallyEditedFields = manuallyEditedFields + "gpsCoordinates"
                                        },
                                        label = { Text("Lng", fontSize = 10.5.sp) },
                                        singleLine = true,
                                        colors = ctecsBorderlessInputColors(),
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("calibration_gps_lng_input")
                                    )
                                }
                            }
                        }
                    }

                    if (smartRefreshStatus.stage != SmartRefreshStage.IDLE) {
                        val stageColor = when (smartRefreshStatus.stage) {
                            SmartRefreshStage.COMPLETED -> SmartCalibrationColors.ActiveGreen
                            SmartRefreshStage.FAILED_RETAINED -> c.error
                            else -> c.accent
                        }
                        Text(
                            text = smartRefreshStatus.displayLabel,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = stageColor,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                    }

                    // 5. Minimal Status & Animated ±2.5 KM Range Indicator
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (c.isDark) Color(0xFF0A0D12) else statusColor.copy(alpha = 0.06f),
                        border = BorderStroke(0.8.dp, statusColor.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("calibration_status_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 7.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            // Row 1: Coverage Status + Non-Overlapping Offset
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = when (coverageStatus) {
                                            KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE -> Icons.Default.CheckCircle
                                            KmzCalibrationCoverageStatus.NOT_CALIBRATED -> Icons.Outlined.Tune
                                            else -> Icons.Default.Warning
                                        },
                                        contentDescription = null,
                                        tint = statusColor,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = coverageStatus.shortLabel,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = statusColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.testTag("calibration_coverage_status_text")
                                    )
                                }

                                val offsetLabel = when {
                                    previewOffsetMetres != null ->
                                        if (previewOffsetMetres >= 0L) "+${previewOffsetMetres} m" else "${previewOffsetMetres} m"
                                    else -> "--"
                                }
                                Text(
                                    text = "Offset $offsetLabel",
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp,
                                    color = statusColor,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.testTag("calibration_offset_text")
                                )
                            }

                            // Row 2: Dynamic status label + remaining coverage + GPS accuracy
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = dynamicStatusLabel,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = dynamicStatusColor,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.testTag("calibration_dynamic_status_text")
                                )

                                val gpsAccText = if (currentGpsAccuracy.isFinite() && currentGpsAccuracy > 0f) {
                                    String.format(Locale.US, "GPS ±%.1fm", currentGpsAccuracy)
                                } else {
                                    "GPS --"
                                }
                                Text(
                                    text = gpsAccText,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    color = dialogColors.textSecondaryColor,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.testTag("calibration_gps_accuracy_text")
                                )
                            }

                            // Animated ±2.5 KM Range Bar
                            if (resolvedActiveCal != null) {
                                val distFromRefM = liveEval?.distanceFromAnchorMetres
                                val coverageRadiusM = resolvedActiveCal.coverageRadiusMetres
                                    .takeIf { it.isFinite() && it > 0.0 }
                                    ?: KmzManualCalibration.DEFAULT_COVERAGE_RADIUS_METRES
                                val remainingM = liveEval?.remainingCoverageMetres?.roundToLong()
                                    ?: distFromRefM?.let { (coverageRadiusM - it).coerceAtLeast(0.0).roundToLong() }

                                val normalizedVehiclePos = liveEval?.takeIf {
                                    it.calibration?.id == resolvedActiveCal.id
                                }?.coverageProgressFraction?.coerceIn(0f, 1f) ?: run {
                                    val signedOffsetFromAnchorM = if (effectiveDistanceAlongForEval != null) {
                                        effectiveDistanceAlongForEval - resolvedActiveCal.anchorDistanceAlongMetres
                                    } else {
                                        0.0
                                    }
                                    ((signedOffsetFromAnchorM / (coverageRadiusM * 2.0)) + 0.5)
                                        .toFloat()
                                        .coerceIn(0f, 1f)
                                }

                                AnimatedCalibrationRangeBar(
                                    calibration = resolvedActiveCal,
                                    vehicleFraction = normalizedVehiclePos,
                                    remainingMetres = remainingM,
                                    isWithinRange = coverageStatus == KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE,
                                    accentColor = c.accent,
                                    textPrimary = dialogColors.titleColor,
                                    textSecondary = dialogColors.textSecondaryColor
                                )

                                if (nextAvailableCal != null && nextAvailableCal.id != resolvedActiveCal.id) {
                                    Text(
                                        text = "Next ${nextAvailableCal.displayCode} · ${nextAvailableCal.formattedManualReference}",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = c.accent,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.testTag("calibration_next_ref_text")
                                    )
                                }
                            } else if (nextAvailableCal != null) {
                                val distToNext = liveEval?.distanceToNextRangeMetres?.roundToLong()
                                val nextLabel = buildString {
                                    append("Next ${nextAvailableCal.displayCode} (${nextAvailableCal.formattedManualReference})")
                                    if (distToNext != null && distToNext > 0L) append(" · ${distToNext} m")
                                }
                                Text(
                                    text = nextLabel,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = c.accent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("calibration_next_ref_text")
                                )
                            }
                        }
                    }

                    // 6. Minimalist 2D Schematic Line Map (AMOLED Black + 1 KM Stones)
                    SmartAnimatedAlignmentTrack(
                        activeRoute = activeRoute,
                        effectiveAlignment = effectiveAlignment,
                        matchResult = matchResult,
                        currentGpsPoint = currentGpsPoint,
                        currentGpsAccuracy = currentGpsAccuracy,
                        speedMps = currentSpeedMps,
                        calibrations = effectiveCalibrationList,
                        activeCalibration = activeCalibrationAtLivePos,
                        activeLaneOrDirection = activeLaneForEval,
                        activeProjectId = defaultProjectId.takeIf { it.isNotBlank() },
                        geometryAlignmentOverride = geometryAlignment,
                        liveOriginalChainageMillimetres = liveAlignmentSync.currentOriginalKmzMillimetres,
                        distanceAlongGeometryOverride = liveAlignmentSync.distanceAlongGeometryMetres,
                        isCalibrationActiveAtCurrentPosition = liveEval?.isCalibratedOutputActive ?: false
                    )

                    // 7. Before / After Chainage Comparison List (Every 500 m)
                    if (activeRoute != null) {
                        BeforeAfterComparisonSection(
                            rows = comparisonRows,
                            scope = comparisonScope,
                            onScopeSelected = { comparisonScope = it },
                            customStartInput = customCompareStartInput,
                            customEndInput = customCompareEndInput,
                            onCustomStartChanged = { customCompareStartInput = it },
                            onCustomEndChanged = { customCompareEndInput = it },
                            cardBgColor = cardBgColor,
                            hairlineBorder = hairlineBorder,
                            titleColor = dialogColors.titleColor,
                            secondaryColor = dialogColors.textSecondaryColor,
                            emptyMessage = if (liveAlignmentSync.isGpsStaleOrUnavailable &&
                                comparisonScope == CalibrationComparisonScope.ACTIVE_RANGE
                            ) {
                                "Waiting for valid live GPS position..."
                            } else {
                                "No alignment chainage points available for this range."
                            }
                        )
                    }

                    // 8. Cumulative KMZ / KML Export Section
                    if (activeRoute != null) {
                        CumulativeExportSection(
                            hasCalibrations = effectiveCalibrationList.isNotEmpty(),
                            verifiedCount = effectiveCalibrationList.count {
                                it.isEnabled && it.verificationStatus == CalibrationVerificationStatus.VERIFIED
                            },
                            exportState = cumulativeExportState,
                            preferredFormat = preferredExportFormat,
                            onPreferredFormatChange = { preferredExportFormat = it },
                            onSaveCumulativeClick = {
                                if (preferredExportFormat == CumulativeExportFormat.KMZ) {
                                    (onExportCumulativeKmz ?: onExportCalibratedRouteClick)()
                                } else {
                                    (onExportCumulativeKml ?: onExportCalibratedRouteClick)()
                                }
                            },
                            onExportKmzClick = {
                                preferredExportFormat = CumulativeExportFormat.KMZ
                                (onExportCumulativeKmz ?: onExportCalibratedRouteClick)()
                            },
                            onExportKmlClick = {
                                preferredExportFormat = CumulativeExportFormat.KML
                                (onExportCumulativeKml ?: onExportCalibratedRouteClick)()
                            },
                            onSaveProjectFileClick = onAppendAllToKmlKmz,
                            cardBgColor = cardBgColor,
                            hairlineBorder = hairlineBorder,
                            titleColor = dialogColors.titleColor,
                            secondaryColor = dialogColors.textSecondaryColor
                        )
                    }

                    // 9. Compact Saved Calibration History List
                    SmartCalibrationChainageListSection(
                        calibrations = effectiveCalibrationList,
                        activeRoute = activeRoute,
                        activeAlignmentId = effectiveAlignment?.id,
                        currentDistanceAlongMetres = effectiveDistanceAlongForEval,
                        activeCalibrationId = if (liveEval != null) {
                            liveEval.calibration?.takeIf { liveEval.isCalibratedOutputActive }?.id
                        } else {
                            activeCalibration?.id
                        },
                        currentOriginalChainageMillimetres = liveRawKmzMillimetres,
                        activeLaneOrDirection = activeLaneForEval,
                        activeProjectId = defaultProjectId.takeIf { it.isNotBlank() },
                        onEditClick = { cal -> calibrationToEdit = cal },
                        onDeleteClick = { cal -> calibrationToDelete = cal },
                        onToggleEnabled = onToggleCalibrationEnabled
                    )
                }
            }
        }
    }

    // Edit Calibration Reference Modal
    calibrationToEdit?.let { targetCal ->
        EditCalibrationReferenceDialog(
            calibration = targetCal,
            currentGpsPoint = currentGpsPoint,
            currentGpsAccuracy = currentGpsAccuracy,
            liveOriginalKmzChainage = liveRawKmzChainage,
            onSaveEdit = { newManualRefText, newOrigText, newGpsPt ->
                onEditCalibration(targetCal.id, newManualRefText, newOrigText, newGpsPt)
                calibrationToEdit = null
            },
            onDismiss = { calibrationToEdit = null }
        )
    }

    // Delete Calibration Reference Confirmation Dialog
    calibrationToDelete?.let { targetCal ->
        DeleteCalibrationConfirmDialog(
            calibration = targetCal,
            onConfirmDelete = {
                onDeleteCalibration(targetCal.id)
                calibrationToDelete = null
            },
            onConfirmDeleteWithFileOption = { removeFromFile ->
                if (onDeleteCalibrationWithFileOption != null) {
                    onDeleteCalibrationWithFileOption(targetCal.id, removeFromFile)
                } else {
                    onDeleteCalibration(targetCal.id)
                }
                calibrationToDelete = null
            },
            onDismiss = { calibrationToDelete = null }
        )
    }
}

/**
 * Minimalist animated ±2.5 km (5 km total) range indicator bar showing Start,
 * Verified Reference diamond, animated current vehicle dot, End, and remaining coverage.
 */
@Composable
private fun AnimatedCalibrationRangeBar(
    calibration: KmzManualCalibration,
    vehicleFraction: Float,
    remainingMetres: Long?,
    isWithinRange: Boolean,
    accentColor: Color,
    textPrimary: Color,
    textSecondary: Color
) {
    val animatedFraction by animateFloatAsState(
        targetValue = vehicleFraction.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
        label = "range_vehicle_fraction"
    )
    val trackColor = textSecondary.copy(alpha = 0.22f)
    val activeFillColor = if (isWithinRange) accentColor else CtecsTheme.colors.warning

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("calibration_range_indicator"),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "${calibration.displayCode} · Ref ${calibration.formattedManualReference}",
                fontFamily = FontFamily.Monospace,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                color = textPrimary,
                maxLines = 1,
                softWrap = false
            )
            if (remainingMetres != null) {
                Text(
                    text = "${remainingMetres} m left",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = activeFillColor,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.testTag("calibration_remaining_coverage_text")
                )
            }
        }

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(16.dp)
        ) {
            val cy = size.height / 2f
            val pad = 6.dp.toPx()
            val barWidth = (size.width - pad * 2f).coerceAtLeast(1f)
            val barH = 3.dp.toPx()

            // Base ±2.5 km range bar
            drawRoundRect(
                color = trackColor,
                topLeft = Offset(pad, cy - barH / 2f),
                size = Size(barWidth, barH),
                cornerRadius = CornerRadius(barH / 2f, barH / 2f)
            )

            // Active coverage fill between center (ref) and current vehicle position
            val refX = pad + barWidth * 0.5f
            val vehX = pad + barWidth * animatedFraction
            val fillLeft = minOf(refX, vehX)
            val fillWidth = kotlin.math.abs(vehX - refX).coerceAtLeast(2.dp.toPx())
            drawRoundRect(
                color = activeFillColor.copy(alpha = 0.78f),
                topLeft = Offset(fillLeft, cy - barH / 2f),
                size = Size(fillWidth, barH),
                cornerRadius = CornerRadius(barH / 2f, barH / 2f)
            )

            // Start & End boundary ticks
            val tickHalf = 4.dp.toPx()
            drawLine(
                color = activeFillColor.copy(alpha = 0.7f),
                start = Offset(pad, cy - tickHalf),
                end = Offset(pad, cy + tickHalf),
                strokeWidth = 1.5.dp.toPx(),
                cap = StrokeCap.Round
            )
            drawLine(
                color = activeFillColor.copy(alpha = 0.7f),
                start = Offset(pad + barWidth, cy - tickHalf),
                end = Offset(pad + barWidth, cy + tickHalf),
                strokeWidth = 1.5.dp.toPx(),
                cap = StrokeCap.Round
            )

            // Verified reference diamond at midpoint
            val dR = 4.5.dp.toPx()
            val diamond = Path().apply {
                moveTo(refX, cy - dR)
                lineTo(refX + dR, cy)
                lineTo(refX, cy + dR)
                lineTo(refX - dR, cy)
                close()
            }
            drawPath(diamond, color = SmartCalibrationColors.ReferenceOrange)

            // Current vehicle dot
            drawCircle(
                color = activeFillColor.copy(alpha = 0.28f),
                radius = 6.5.dp.toPx(),
                center = Offset(vehX, cy)
            )
            drawCircle(
                color = activeFillColor,
                radius = 3.5.dp.toPx(),
                center = Offset(vehX, cy)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = calibration.startChainage.format(),
                fontFamily = FontFamily.Monospace,
                fontSize = 9.5.sp,
                color = textSecondary,
                maxLines = 1,
                softWrap = false
            )
            Text(
                text = calibration.formattedManualReference,
                fontFamily = FontFamily.Monospace,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = SmartCalibrationColors.ReferenceOrange,
                maxLines = 1,
                softWrap = false
            )
            Text(
                text = calibration.endChainage.format(),
                fontFamily = FontFamily.Monospace,
                fontSize = 9.5.sp,
                color = textSecondary,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

/**
 * Compact scrollable Before/After chainage comparison table generated at exact 500 m intervals
 * from real alignment geometry and active/verified calibrations.
 */
@Composable
private fun BeforeAfterComparisonSection(
    rows: List<ChainageComparisonRow>,
    scope: CalibrationComparisonScope,
    onScopeSelected: (CalibrationComparisonScope) -> Unit,
    customStartInput: String,
    customEndInput: String,
    onCustomStartChanged: (String) -> Unit,
    onCustomEndChanged: (String) -> Unit,
    cardBgColor: Color,
    hairlineBorder: Color,
    titleColor: Color,
    secondaryColor: Color,
    emptyMessage: String = "No alignment chainage points available for this range."
) {
    val c = CtecsTheme.colors

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = cardBgColor,
        border = BorderStroke(0.8.dp, hairlineBorder),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("calibration_before_after_section")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            // Header + Scope selector chips
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Before / After · 500 m",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = titleColor,
                    maxLines = 1
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    CalibrationComparisonScope.entries.forEach { entry ->
                        val selected = entry == scope
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = if (selected) c.accent.copy(alpha = 0.18f) else Color.Transparent,
                            border = BorderStroke(
                                0.7.dp,
                                if (selected) c.accent.copy(alpha = 0.75f) else hairlineBorder
                            ),
                            modifier = Modifier
                                .clickable { onScopeSelected(entry) }
                                .testTag("comparison_scope_${entry.name.lowercase(Locale.US)}")
                        ) {
                            Text(
                                text = entry.label,
                                fontSize = 9.5.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) c.accent else secondaryColor,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.5.dp)
                            )
                        }
                    }
                }
            }

            // Custom range compact Start / End inputs
            AnimatedVisibility(visible = scope == CalibrationComparisonScope.CUSTOM_RANGE) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedTextField(
                        value = customStartInput,
                        onValueChange = onCustomStartChanged,
                        label = { Text("From", fontSize = 10.sp) },
                        placeholder = { Text("163+500", fontSize = 10.5.sp) },
                        singleLine = true,
                        colors = ctecsBorderlessInputColors(),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("comparison_custom_start_input")
                    )
                    OutlinedTextField(
                        value = customEndInput,
                        onValueChange = onCustomEndChanged,
                        label = { Text("To", fontSize = 10.sp) },
                        placeholder = { Text("168+500", fontSize = 10.5.sp) },
                        singleLine = true,
                        colors = ctecsBorderlessInputColors(),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("comparison_custom_end_input")
                    )
                }
            }

            // Column headers
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 1.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Original",
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = secondaryColor,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "Corrected",
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = secondaryColor,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "Offset",
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = secondaryColor,
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(0.8f)
                )
            }

            HorizontalDivider(thickness = 0.6.dp, color = hairlineBorder)

            if (rows.isEmpty()) {
                Text(
                    text = emptyMessage,
                    fontSize = 10.5.sp,
                    color = secondaryColor,
                    modifier = Modifier
                        .padding(vertical = 6.dp, horizontal = 4.dp)
                        .testTag("comparison_table_empty_text")
                )
            } else {
                val tableScrollState = rememberScrollState()
                val firstRowCh = rows.firstOrNull()?.originalKmzMetres
                val lastRowCh = rows.lastOrNull()?.originalKmzMetres
                val currentRowIdx = rows.indexOfFirst { it.isCurrentVehicleRow }
                LaunchedEffect(scope, firstRowCh, lastRowCh, currentRowIdx, tableScrollState.maxValue) {
                    if (currentRowIdx > 1 && rows.size > 5 && tableScrollState.maxValue > 0) {
                        val fraction = ((currentRowIdx - 1).toFloat() / (rows.size - 1).coerceAtLeast(1))
                            .coerceIn(0f, 1f)
                        tableScrollState.scrollTo((tableScrollState.maxValue * fraction).toInt())
                    } else {
                        tableScrollState.scrollTo(0)
                    }
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 176.dp)
                        .verticalScroll(tableScrollState),
                    verticalArrangement = Arrangement.spacedBy(1.dp)
                ) {
                    rows.forEachIndexed { idx, row ->
                        val rowBg by animateColorAsState(
                            targetValue = when {
                                row.isCurrentVehicleRow -> c.accent.copy(alpha = 0.16f)
                                row.isVerifiedReference -> SmartCalibrationColors.ReferenceOrange.copy(alpha = 0.10f)
                                else -> Color.Transparent
                            },
                            animationSpec = tween(220),
                            label = "cmp_row_bg_$idx"
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(5.dp))
                                .background(rowBg)
                                .padding(horizontal = 4.dp, vertical = 3.5.dp)
                                .then(
                                    if (row.isCurrentVehicleRow) Modifier.testTag("comparison_row_current")
                                    else if (row.isVerifiedReference) Modifier.testTag("comparison_row_ref")
                                    else Modifier
                                ),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(
                                    text = row.originalFormatted,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.5.sp,
                                    fontWeight = if (row.isCurrentVehicleRow || row.isVerifiedReference) FontWeight.Bold else FontWeight.Normal,
                                    color = titleColor,
                                    maxLines = 1,
                                    softWrap = false
                                )
                                if (row.isVerifiedReference) {
                                    Text(
                                        text = "REF",
                                        fontSize = 8.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = SmartCalibrationColors.ReferenceOrange,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                            Text(
                                text = row.correctedFormatted,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.5.sp,
                                fontWeight = if (row.isCalibrated || row.isCurrentVehicleRow) FontWeight.Bold else FontWeight.Normal,
                                color = when {
                                    row.isCurrentVehicleRow -> c.accent
                                    row.isCalibrated -> titleColor
                                    else -> secondaryColor
                                },
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = if (row.isCalibrated) row.formattedOffset else "—",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.5.sp,
                                fontWeight = if (row.isCalibrated) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (row.isCalibrated) c.accent else secondaryColor,
                                textAlign = TextAlign.End,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.weight(0.8f)
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Compact Cumulative KMZ/KML Export strip with one-tap Save Cumulative shortcut,
 * explicit Save KMZ & Save KML actions, real animated progress, and saved-location feedback.
 */
@Composable
private fun CumulativeExportSection(
    hasCalibrations: Boolean,
    verifiedCount: Int,
    exportState: CumulativeExportUiState,
    preferredFormat: CumulativeExportFormat,
    onPreferredFormatChange: (CumulativeExportFormat) -> Unit,
    onSaveCumulativeClick: () -> Unit,
    onExportKmzClick: () -> Unit,
    onExportKmlClick: () -> Unit,
    onSaveProjectFileClick: () -> Unit,
    cardBgColor: Color,
    hairlineBorder: Color,
    titleColor: Color,
    secondaryColor: Color
) {
    val c = CtecsTheme.colors

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = cardBgColor,
        border = BorderStroke(0.8.dp, hairlineBorder),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("calibration_cumulative_export_section")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Cumulative Export",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = titleColor,
                    maxLines = 1
                )
                Text(
                    text = "$verifiedCount verified · Original preserved",
                    fontSize = 9.5.sp,
                    color = secondaryColor,
                    maxLines = 1,
                    softWrap = false
                )
            }

            // Primary compact row: Save Cumulative + KMZ + KML
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedButton(
                    onClick = onSaveCumulativeClick,
                    enabled = !exportState.isExporting,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 3.dp),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(0.9.dp, c.accent.copy(alpha = 0.7f)),
                    modifier = Modifier
                        .weight(1.3f)
                        .defaultMinSize(minHeight = 32.dp)
                        .testTag("calibration_save_cumulative_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.FileDownload,
                        contentDescription = null,
                        tint = c.accent,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Save Cumulative",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = c.accent,
                        maxLines = 1,
                        softWrap = false
                    )
                }

                OutlinedButton(
                    onClick = onExportKmzClick,
                    enabled = !exportState.isExporting,
                    contentPadding = PaddingValues(horizontal = 7.dp, vertical = 3.dp),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(
                        0.8.dp,
                        if (preferredFormat == CumulativeExportFormat.KMZ) c.accent.copy(alpha = 0.5f) else hairlineBorder
                    ),
                    modifier = Modifier
                        .weight(0.75f)
                        .defaultMinSize(minHeight = 32.dp)
                        .testTag("calibration_export_kmz_button")
                ) {
                    Text(
                        text = "KMZ",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = titleColor,
                        maxLines = 1,
                        softWrap = false
                    )
                }

                OutlinedButton(
                    onClick = onExportKmlClick,
                    enabled = !exportState.isExporting,
                    contentPadding = PaddingValues(horizontal = 7.dp, vertical = 3.dp),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(
                        0.8.dp,
                        if (preferredFormat == CumulativeExportFormat.KML) c.accent.copy(alpha = 0.5f) else hairlineBorder
                    ),
                    modifier = Modifier
                        .weight(0.75f)
                        .defaultMinSize(minHeight = 32.dp)
                        .testTag("calibration_export_kml_button")
                ) {
                    Text(
                        text = "KML",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = titleColor,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            if (hasCalibrations) {
                OutlinedButton(
                    onClick = onSaveProjectFileClick,
                    enabled = !exportState.isExporting,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(0.8.dp, hairlineBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 30.dp)
                        .testTag("calibration_save_kml_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Save,
                        contentDescription = null,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Sync Calibrations to Project File",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            if (exportState.isExporting) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    LinearProgressIndicator(
                        progress = { exportState.progress.coerceIn(0f, 1f) },
                        color = c.accent,
                        trackColor = hairlineBorder,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp))
                    )
                    Text(
                        text = exportState.lastMessage?.takeIf { it.isNotBlank() }
                            ?: "Exporting ${exportState.activeFormat?.displayLabel ?: "KMZ"}...",
                        fontSize = 10.sp,
                        color = c.accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("calibration_export_status_text")
                    )
                }
            } else if (exportState.isError && !exportState.lastMessage.isNullOrBlank()) {
                Text(
                    text = exportState.lastMessage,
                    fontSize = 10.sp,
                    color = c.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("calibration_export_status_text")
                )
            } else if (!exportState.lastSavedLocation.isNullOrBlank() || !exportState.lastMessage.isNullOrBlank()) {
                val savedSummary = exportState.lastMessage?.takeIf { it.isNotBlank() }
                    ?: "Saved to ${exportState.lastSavedLocation}"
                Text(
                    text = savedSummary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.success,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("calibration_export_status_text")
                )
            }
        }
    }
}

@Composable
fun SmartCalibrationSuggestionCard(
    suggestion: KmzCalibrationSuggestion,
    onQuickFillSuggestedReference: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    val badgeColor = when (suggestion.status) {
        KmzCalibrationSuggestionStatus.ELIGIBLE_SUGGEST_CALIBRATION -> c.success
        KmzCalibrationSuggestionStatus.WAIT_POOR_GPS_ACCURACY,
        KmzCalibrationSuggestionStatus.RECHECK_EXCESSIVE_LATERAL_OFFSET,
        KmzCalibrationSuggestionStatus.WAIT_STABILIZING_SAMPLES,
        KmzCalibrationSuggestionStatus.OUT_OF_ALIGNMENT_RANGE -> c.warning
        KmzCalibrationSuggestionStatus.CONFLICTING_REFERENCE_NEARBY -> c.accent
        KmzCalibrationSuggestionStatus.ALIGNMENT_OR_GPS_UNAVAILABLE -> c.textSecondary
    }
    val canPrefill = suggestion.isEligible && suggestion.originalKmzChainage != null

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = badgeColor.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.28f)),
        modifier = modifier
            .fillMaxWidth()
            .testTag("smart_calibration_suggestion_card")
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        tint = badgeColor,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "Calibration Suggestion",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = c.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = badgeColor.copy(alpha = 0.16f),
                    modifier = if (canPrefill) {
                        Modifier.clickable {
                            suggestion.originalKmzChainage?.let { onQuickFillSuggestedReference(it.format()) }
                        }
                    } else {
                        Modifier
                    }
                ) {
                    Text(
                        text = suggestion.status.badgeLabel,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        color = badgeColor,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .padding(horizontal = 7.dp, vertical = 2.5.dp)
                            .testTag("smart_calibration_suggestion_badge")
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(1.dp)
                ) {
                    Text(
                        text = suggestion.telemetryLine,
                        fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace,
                        color = c.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("smart_calibration_suggestion_telemetry")
                    )
                    Text(
                        text = suggestion.guidanceMessage,
                        fontSize = 10.5.sp,
                        color = c.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("smart_calibration_suggestion_guidance")
                    )
                }

                if (canPrefill && suggestion.originalKmzChainage != null) {
                    TextButton(
                        onClick = {
                            onQuickFillSuggestedReference(suggestion.originalKmzChainage.format())
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 32.dp)
                            .testTag("suggestion_prefill_button")
                    ) {
                        Text(
                            text = "Prefill ${suggestion.originalKmzChainage.format()}",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = c.success,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SmartCalibrationChainageListSection(
    calibrations: List<KmzManualCalibration>,
    activeRoute: RouteData?,
    activeAlignmentId: String?,
    currentDistanceAlongMetres: Double?,
    activeCalibrationId: String?,
    onEditClick: (KmzManualCalibration) -> Unit,
    onDeleteClick: (KmzManualCalibration) -> Unit,
    onToggleEnabled: ((String, Boolean) -> Unit)? = null,
    modifier: Modifier = Modifier,
    currentOriginalChainageMillimetres: Long? = null,
    activeLaneOrDirection: String? = null,
    activeProjectId: String? = null
) {
    val c = CtecsTheme.colors
    val sdf = remember { SimpleDateFormat("dd MMM, hh:mm a", Locale.US) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("smart_calibration_chainage_list_section"),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        // List Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Calibration Chainage List (${calibrations.size})",
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
                color = c.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .testTag("smart_calibration_list_header")
            )
            Text(
                text = "±2.5 km (5 km)",
                fontSize = 11.sp,
                color = c.textSecondary,
                maxLines = 1,
                softWrap = false
            )
        }

        if (calibrations.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = c.secondarySurface,
                border = BorderStroke(1.dp, c.subtleSeparator),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("smart_calibration_list_empty")
            ) {
                Text(
                    text = "No manual reference chainages saved yet. Enter a verified site chainage above to calibrate within ±2.5 km (5 km total).",
                    fontSize = 11.5.sp,
                    color = c.textSecondary,
                    modifier = Modifier.padding(10.dp)
                )
            }
        } else {
            calibrations.forEach { cal ->
                val recordStatus = remember(
                    cal,
                    activeRoute,
                    activeAlignmentId,
                    currentDistanceAlongMetres,
                    activeCalibrationId,
                    currentOriginalChainageMillimetres,
                    activeLaneOrDirection,
                    activeProjectId
                ) {
                    KmzCalibrationEngine.evaluateRecordStatus(
                        calibration = cal,
                        routeData = activeRoute,
                        activeAlignmentId = activeAlignmentId,
                        currentDistanceAlongMetres = currentDistanceAlongMetres,
                        activeCalibrationId = activeCalibrationId,
                        currentOriginalChainageMillimetres = currentOriginalChainageMillimetres,
                        activeLaneOrDirection = activeLaneOrDirection,
                        activeProjectId = activeProjectId
                    )
                }
                val isHighlightedActive = recordStatus == KmzCalibrationRecordStatus.ACTIVE
                val statusBadgeColor = when (recordStatus) {
                    KmzCalibrationRecordStatus.ACTIVE -> c.success
                    KmzCalibrationRecordStatus.OUTSIDE_COVERAGE -> c.warning
                    KmzCalibrationRecordStatus.INACTIVE -> c.textSecondary
                    KmzCalibrationRecordStatus.INVALID -> c.error
                }
                val totalKmLabel = String.format(Locale.US, "%.1f km", cal.totalCoverageMetres / 1000.0)

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (isHighlightedActive) c.success.copy(alpha = 0.08f) else c.secondarySurface,
                    border = BorderStroke(
                        width = if (isHighlightedActive) 1.4.dp else 1.dp,
                        color = if (isHighlightedActive) c.success.copy(alpha = 0.55f) else c.subtleSeparator
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("calibration_list_item_${cal.id}")
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        // Row 1: Prominent Calibration ID + Reference Chainage + Correction Offset
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "${cal.displayCode} · Ref ${cal.formattedManualReference}",
                                fontSize = 14.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                color = c.textPrimary,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("calibration_item_manual_ref_${cal.id}")
                            )
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = c.accent.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = cal.formattedOffset,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.5.sp,
                                    color = c.accent,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier
                                        .padding(horizontal = 7.dp, vertical = 2.dp)
                                        .testTag("calibration_item_offset_${cal.id}")
                                )
                            }
                        }

                        // Row 2: Horizontal Status Badges (NEVER vertically wrapped) + Aligned Edit / Delete Actions
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FlowRow(
                                modifier = Modifier.weight(1f),
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = statusBadgeColor.copy(alpha = 0.16f),
                                    border = BorderStroke(0.75.dp, statusBadgeColor.copy(alpha = 0.35f))
                                ) {
                                    Text(
                                        text = recordStatus.label,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = statusBadgeColor,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier
                                            .padding(horizontal = 7.dp, vertical = 2.dp)
                                            .testTag("calibration_item_status_${cal.id}")
                                    )
                                }
                                if (cal.appendedToKmlKmz) {
                                    Surface(
                                        shape = RoundedCornerShape(5.dp),
                                        color = SmartCalibrationColors.SavedCyan.copy(alpha = 0.15f)
                                    ) {
                                        Text(
                                            text = "KML/KMZ",
                                            fontSize = 9.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = SmartCalibrationColors.SavedCyan,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                if (cal.isManuallyAdjusted) {
                                    Surface(
                                        shape = RoundedCornerShape(5.dp),
                                        color = SmartCalibrationColors.ReferenceOrange.copy(alpha = 0.15f)
                                    ) {
                                        Text(
                                            text = "Edited",
                                            fontSize = 9.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = SmartCalibrationColors.ReferenceOrange,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                IconButton(
                                    onClick = { onEditClick(cal) },
                                    modifier = Modifier
                                        .size(34.dp)
                                        .testTag("calibration_item_edit_button_${cal.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Edit,
                                        contentDescription = "Edit calibration reference ${cal.formattedManualReference}",
                                        tint = c.accent,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { onDeleteClick(cal) },
                                    modifier = Modifier
                                        .size(34.dp)
                                        .testTag("calibration_item_delete_button_${cal.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Delete,
                                        contentDescription = "Delete calibration reference ${cal.formattedManualReference}",
                                        tint = c.error,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }
                        }

                        // Row 3: Original KMZ/KML Chainage & Alignment
                        val alignmentLabel = cal.alignmentName.ifBlank { cal.routeFileName.ifBlank { cal.routeId } }
                        Text(
                            text = "Original KMZ/KML: ${cal.formattedOriginalKmz} · $alignmentLabel",
                            fontSize = 11.sp,
                            color = c.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("calibration_item_original_kmz_${cal.id}")
                        )

                        // Row 4: GPS Accuracy, Centerline Offset & Saved Date/Time
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "GPS ${cal.formattedGpsAccuracy} · Centerline ${cal.formattedLateralOffset}",
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = c.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("calibration_item_gps_lateral_${cal.id}")
                            )
                            Text(
                                text = sdf.format(Date(cal.updatedAtMs)),
                                fontSize = 10.sp,
                                color = c.textSecondary,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.testTag("calibration_item_datetime_${cal.id}")
                            )
                        }

                        // Row 5: Clean Coverage Range & Enable/Disable Switch
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Range: ${cal.formattedBoundarySpan} ($totalKmLabel)",
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = c.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("calibration_item_coverage_${cal.id}")
                            )
                            if (onToggleEnabled != null) {
                                Switch(
                                    checked = cal.isEnabled,
                                    onCheckedChange = { enabled -> onToggleEnabled(cal.id, enabled) },
                                    modifier = Modifier
                                        .height(28.dp)
                                        .scale(0.82f)
                                        .testTag("calibration_item_enable_switch_${cal.id}")
                                )
                            }
                        }

                        // Preserved Calibration Edit History indicator
                        if (cal.editHistory.isNotEmpty()) {
                            val latestHist = cal.editHistory.last()
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.testTag("calibration_item_history_${cal.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.History,
                                    contentDescription = null,
                                    tint = c.accentSecondary,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = "History (${cal.editHistory.size}): Prev ${latestHist.previousManualReferenceChainage.format()} (${latestHist.formattedPreviousOffset})",
                                    fontSize = 10.sp,
                                    color = c.accentSecondary,
                                    maxLines = 1,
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

@Composable
fun EditCalibrationReferenceDialog(
    calibration: KmzManualCalibration,
    currentGpsPoint: GeoPoint?,
    currentGpsAccuracy: Float,
    liveOriginalKmzChainage: Chainage?,
    onSaveEdit: (
        newManualReferenceInput: String,
        newOriginalKmzInput: String?,
        newGpsPoint: GeoPoint?
    ) -> Unit,
    onDismiss: () -> Unit
) {
    val c = CtecsTheme.colors
    val dialogColors = rememberDialogColors()

    var manualRefText by rememberSaveable(calibration.id) {
        mutableStateOf(calibration.formattedManualReference)
    }
    var origRefText by rememberSaveable(calibration.id) {
        mutableStateOf(calibration.formattedOriginalKmz)
    }
    var useCurrentLiveGps by rememberSaveable(calibration.id) {
        mutableStateOf(false)
    }

    val (parsedManualMm, manualErr) = remember(manualRefText) {
        KmzCalibrationEngine.parseManualReferenceChainageMillimetres(manualRefText)
    }
    val (parsedOrigMm, origErr) = remember(origRefText) {
        KmzCalibrationEngine.parseManualReferenceChainageMillimetres(origRefText)
    }

    val recalculatedOffsetMm = remember(parsedManualMm, parsedOrigMm) {
        if (parsedManualMm != null && parsedOrigMm != null) {
            parsedManualMm - parsedOrigMm
        } else null
    }

    val canSave = parsedManualMm != null && manualErr == null && parsedOrigMm != null && origErr == null

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = dialogColors.shape,
        containerColor = dialogColors.containerColor,
        tonalElevation = 0.dp,
        modifier = Modifier.testTag("calibration_edit_dialog"),
        title = {
            Text(
                text = "Edit Calibration Reference",
                fontWeight = FontWeight.Bold,
                color = dialogColors.titleColor
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = manualRefText,
                    onValueChange = { manualRefText = it },
                    label = { Text("Verified Manual Reference Chainage") },
                    singleLine = true,
                    isError = manualErr != null,
                    supportingText = manualErr?.let { err -> { Text(err, color = c.error) } },
                    colors = ctecsBorderlessInputColors(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_calibration_manual_ref_input")
                )

                OutlinedTextField(
                    value = origRefText,
                    onValueChange = { origRefText = it },
                    label = { Text("Original KMZ/KML Reference Chainage") },
                    singleLine = true,
                    isError = origErr != null,
                    supportingText = origErr?.let { err -> { Text(err, color = c.error) } },
                    colors = ctecsBorderlessInputColors(),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_calibration_original_kmz_input")
                )

                if (currentGpsPoint != null && liveOriginalKmzChainage != null) {
                    OutlinedButton(
                        onClick = {
                            useCurrentLiveGps = true
                            origRefText = liveOriginalKmzChainage.format()
                        },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("edit_calibration_use_live_gps_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.MyLocation,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Use Live GPS Position (${liveOriginalKmzChainage.format()} • ±${currentGpsAccuracy.toInt()}m)",
                            fontSize = 12.sp
                        )
                    }
                }

                val offsetFormatted = recalculatedOffsetMm?.let {
                    Chainage.formatOffsetMetresStandard(it)
                } ?: "--"
                Text(
                    text = "Recalculated Correction Offset: $offsetFormatted",
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.5.sp,
                    color = c.accent,
                    modifier = Modifier.testTag("edit_calibration_recalculated_offset_text")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSaveEdit(
                        manualRefText.trim(),
                        origRefText.trim(),
                        if (useCurrentLiveGps) currentGpsPoint else null
                    )
                },
                enabled = canSave,
                colors = ButtonDefaults.buttonColors(
                    containerColor = c.accent,
                    contentColor = c.onAccent
                ),
                modifier = Modifier.testTag("edit_calibration_save_button")
            ) {
                Text("Save Changes", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("edit_calibration_cancel_button")
            ) {
                Text("Cancel", color = dialogColors.textSecondaryColor)
            }
        }
    )
}

@Composable
fun DeleteCalibrationConfirmDialog(
    calibration: KmzManualCalibration,
    onConfirmDelete: () -> Unit,
    onConfirmDeleteWithFileOption: ((removeFromKmlKmz: Boolean) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val c = CtecsTheme.colors
    val dialogColors = rememberDialogColors()
    var removeFromKmlKmz by remember(calibration.id) { mutableStateOf(calibration.appendedToKmlKmz) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = dialogColors.shape,
        containerColor = dialogColors.containerColor,
        tonalElevation = 0.dp,
        modifier = Modifier.testTag("calibration_delete_confirm_dialog"),
        title = {
            Text(
                text = "Delete Calibration Reference?",
                fontWeight = FontWeight.Bold,
                color = dialogColors.titleColor
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Delete ${calibration.displayCode} (${calibration.formattedManualReference}, Range ${calibration.formattedBoundarySpan}, Offset ${calibration.formattedOffset})? " +
                        "This removes only this calibration record and restores original KMZ/KML chainage where no other calibration applies. Original KMZ/KML geometry is never deleted.",
                    color = dialogColors.textSecondaryColor,
                    fontSize = 13.sp
                )
                if (calibration.appendedToKmlKmz && onConfirmDeleteWithFileOption != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = removeFromKmlKmz,
                            onCheckedChange = { removeFromKmlKmz = it }
                        )
                        Text(
                            text = "Also remove from project KML/KMZ file",
                            fontSize = 12.sp,
                            color = dialogColors.titleColor
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (onConfirmDeleteWithFileOption != null) {
                        onConfirmDeleteWithFileOption(removeFromKmlKmz)
                    } else {
                        onConfirmDelete()
                    }
                },
                modifier = Modifier.testTag("calibration_delete_confirm_button")
            ) {
                Text("Delete", color = c.error, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("calibration_delete_cancel_button")
            ) {
                Text("Cancel", color = dialogColors.textSecondaryColor)
            }
        }
    )
}

@Composable
fun ChainageSourceBadge(
    source: ChainageSource,
    isDark: Boolean = false,
    modifier: Modifier = Modifier,
    validationStatus: String? = null
) {
    val c = CtecsTheme.colors
    val isActiveCorrected = source == ChainageSource.CUSTOM_CORRECTION
    val badgeColor = when {
        !isActiveCorrected && (validationStatus == KmzCalibrationCoverageStatus.OUTSIDE_2KM_RANGE.name ||
            validationStatus == KmzCalibrationCoverageStatus.ALIGNMENT_MISMATCH.name ||
            validationStatus == KmzCalibrationCoverageStatus.GPS_UNAVAILABLE.name) -> c.warning
        source == ChainageSource.MANUAL -> c.error
        source == ChainageSource.CUSTOM_CORRECTION -> c.accentSecondary
        source == ChainageSource.KMZ -> c.success
        else -> c.textSecondary
    }
    val label = when {
        !isActiveCorrected && validationStatus == KmzCalibrationCoverageStatus.OUTSIDE_2KM_RANGE.name -> "OUTSIDE 2.5KM"
        !isActiveCorrected && validationStatus == KmzCalibrationCoverageStatus.ALIGNMENT_MISMATCH.name -> "ALIGN CHANGED"
        else -> source.label
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(badgeColor.copy(alpha = if (isDark) 0.22f else 0.14f))
            .padding(horizontal = 6.dp, vertical = 2.dp)
    ) {
        Text(
            text = label,
            color = badgeColor,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

private fun resolveDisplayFileName(context: android.content.Context, uri: Uri): String? {
    return try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) c.getString(idx) else null
            } else null
        } ?: uri.lastPathSegment?.substringAfterLast('/')
    } catch (_: Exception) {
        uri.lastPathSegment?.substringAfterLast('/')
    }
}
