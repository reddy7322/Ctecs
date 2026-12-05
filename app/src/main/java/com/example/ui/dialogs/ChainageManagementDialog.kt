package com.example.ui.dialogs

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.geo.KmzCalibrationEngine
import com.example.model.CalibrationValidationOutcome
import com.example.model.CalibrationVerificationStatus
import com.example.model.Chainage
import com.example.model.ChainageMatchResult
import com.example.model.ChainageSource
import com.example.model.GeoPoint
import com.example.model.KmzCalibrationCoverageStatus
import com.example.model.KmzCalibrationRecordStatus
import com.example.model.KmzCalibrationSuggestion
import com.example.model.KmzCalibrationSuggestionStatus
import com.example.model.KmzManualCalibration
import com.example.model.MatchConfidence
import com.example.model.RouteData
import com.example.model.SmartRefreshStage
import com.example.model.SmartRefreshStatus
import com.example.ui.MainViewModel
import com.example.ui.calibration.SmartAnimatedAlignmentTrack
import com.example.ui.calibration.SmartCalibrationColors
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.SmartFadeDivider
import com.example.ui.theme.ctecsBorderlessInputColors
import com.example.ui.theme.rememberDialogColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToLong

/**
 * Smart KMZ/KML Manual Reference Chainage Calibration Dialog.
 *
 * Includes:
 * - Centralized Manual Reference Chainage Calibration (±2 km coverage in both directions)
 * - Smart Calibration Suggestion Engine (GPS <= ±5 m, lateral offset <= 20 m, never auto-applied)
 * - Left / Right Parallel Centerline Offset Detection display
 * - Smart Animated Alignment Tracking along real offline KMZ/KML geometry
 * - Smart Calibration Chainage List with full Edit (with history) and Delete (with confirmation)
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

    val safLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val fileName = resolveDisplayFileName(context, uri) ?: "imported_route.kmz"
            viewModel.importRoute(uri, fileName)
        }
    }

    val exportCalibratedRouteLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/vnd.google-earth.kmz")
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.exportCalibratedRouteFileToUri(uri)
        }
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
            val baseName = activeRoute?.fileName?.ifBlank { "calibrated_route.kmz" } ?: "calibrated_route.kmz"
            exportCalibratedRouteLauncher.launch(baseName)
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
    onSelectAlignment: (String?) -> Unit = {},
    onImportKmzClick: () -> Unit = {},
    onCaptureGpsClick: () -> Unit = {},
    onForceRefreshAll: () -> Unit = {},
    onAppendAllToKmlKmz: () -> Unit = {},
    onExportCalibratedRouteClick: () -> Unit = {},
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

    val effectiveAlignment = remember(activeRoute, matchResult.matchedAlignmentId) {
        activeRoute?.let {
            KmzCalibrationEngine.resolveEffectiveAlignment(
                routeData = it,
                alignmentId = matchResult.matchedAlignmentId.takeIf { id -> id.isNotBlank() }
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

    var calibrationToEdit by remember { mutableStateOf<KmzManualCalibration?>(null) }
    var calibrationToDelete by remember { mutableStateOf<KmzManualCalibration?>(null) }

    val liveRawKmzChainage: Chainage? = remember(matchResult, activeRoute?.id, currentGpsPoint) {
        when {
            matchResult.rawUncorrectedChainage != null &&
                matchResult.confidence != MatchConfidence.NO_MATCH -> matchResult.rawUncorrectedChainage
            (matchResult.source == ChainageSource.KMZ || matchResult.source == ChainageSource.CUSTOM_CORRECTION) &&
                matchResult.chainage != null &&
                matchResult.confidence != MatchConfidence.NO_MATCH -> matchResult.chainage
            activeRoute != null && currentGpsPoint != null && effectiveAlignment != null -> {
                KmzCalibrationEngine.resolveAlignmentPositionFromGps(
                    routeData = activeRoute,
                    alignment = effectiveAlignment,
                    gpsPoint = currentGpsPoint,
                    gpsAccuracy = currentGpsAccuracy
                )?.let { Chainage(it.originalKmzMetres) }
            }
            else -> null
        }
    }

    val (parsedManualRef, parseError) = remember(manualRefInput) {
        if (manualRefInput.isBlank()) null to null
        else KmzCalibrationEngine.parseManualReferenceChainage(manualRefInput)
    }

    // Automatically update Start (-2,500 m) and End (+2,500 m) when Reference changes, UNLESS manually adjusted
    LaunchedEffect(parsedManualRef?.metres, manuallyEditedFields) {
        val refM = parsedManualRef?.metres ?: return@LaunchedEffect
        if ("startChainage" !in manuallyEditedFields) {
            startChainageInput = Chainage((refM - 2500L).coerceAtLeast(0L)).format()
        }
        if ("endChainage" !in manuallyEditedFields) {
            endChainageInput = Chainage(refM + 2500L).format()
        }
    }

    // Automatically update verified GPS coordinates when live GPS updates, UNLESS manually adjusted
    LaunchedEffect(currentGpsPoint?.latitude, currentGpsPoint?.longitude, currentGpsAccuracy, manuallyEditedFields) {
        if (currentGpsPoint != null && currentGpsAccuracy in 0.01f..25f && "gpsCoordinates" !in manuallyEditedFields) {
            gpsLatInput = String.format(Locale.US, "%.6f", currentGpsPoint.latitude)
            gpsLngInput = String.format(Locale.US, "%.6f", currentGpsPoint.longitude)
        }
    }

    val (parsedStartCh, startChError) = remember(startChainageInput) {
        if (startChainageInput.isBlank()) null to null
        else KmzCalibrationEngine.parseManualReferenceChainage(startChainageInput)
    }
    val (parsedEndCh, endChError) = remember(endChainageInput) {
        if (endChainageInput.isBlank()) null to null
        else KmzCalibrationEngine.parseManualReferenceChainage(endChainageInput)
    }
    val rangeOrderError = remember(parsedStartCh, parsedEndCh, parsedManualRef) {
        when {
            parsedStartCh != null && parsedEndCh != null && parsedEndCh.metres <= parsedStartCh.metres ->
                "End chainage must be greater than Start chainage"
            parsedStartCh != null && parsedManualRef != null && parsedStartCh.metres > parsedManualRef.metres ->
                "Start chainage cannot exceed Reference chainage"
            parsedEndCh != null && parsedManualRef != null && parsedEndCh.metres < parsedManualRef.metres ->
                "End chainage cannot be below Reference chainage"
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

    val liveEval = remember(
        matchResult,
        liveRawKmzChainage,
        activeRoute,
        calibrationMapForEval,
        effectiveAlignment?.id
    ) {
        if (activeRoute != null && liveRawKmzChainage != null) {
            KmzCalibrationEngine.evaluateAndApply(
                rawChainage = liveRawKmzChainage,
                distanceAlongAlignmentMetres = matchResult.distanceAlongAlignmentMetres,
                routeData = activeRoute,
                calibrations = calibrationMapForEval,
                matchedAlignmentId = effectiveAlignment?.id.orEmpty(),
                matchedAlignmentName = effectiveAlignment?.name.orEmpty()
            )
        } else {
            null
        }
    }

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

    val previewOffsetMetres: Long? = remember(parsedManualRef, liveRawKmzChainage, activeCalibration) {
        when {
            parsedManualRef != null && liveRawKmzChainage != null ->
                parsedManualRef.metres - liveRawKmzChainage.metres
            activeCalibration != null -> activeCalibration.offsetMetres
            else -> null
        }
    }

    val previewCorrectedChainage: Chainage? = remember(parsedManualRef, liveRawKmzChainage, previewOffsetMetres) {
        when {
            parsedManualRef != null && liveRawKmzChainage != null ->
                Chainage(liveRawKmzChainage.metres + (parsedManualRef.metres - liveRawKmzChainage.metres))
            liveRawKmzChainage != null && previewOffsetMetres != null ->
                Chainage(liveRawKmzChainage.metres + previewOffsetMetres)
            else -> null
        }
    }

    val coverageStatus: KmzCalibrationCoverageStatus = remember(liveEval, activeCalibration, currentGpsPoint, activeRoute) {
        when {
            liveEval != null -> liveEval.status
            activeCalibration != null && currentGpsPoint == null -> KmzCalibrationCoverageStatus.GPS_UNAVAILABLE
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

    val canApply = activeRoute != null &&
        liveRawKmzChainage != null &&
        parsedManualRef != null &&
        parseError == null &&
        startChError == null &&
        endChError == null &&
        rangeOrderError == null

    fun submitCalibration() {
        focusManager.clearFocus()
        keyboardController?.hide()
        if (onApplySmartCalibration != null) {
            onApplySmartCalibration(
                manualRefInput.trim(),
                liveRawKmzChainage?.metres,
                parsedManualGpsPoint ?: currentGpsPoint,
                effectiveAlignment?.id,
                calibrationCodeInput.trim().ifBlank { nextAutoCode },
                projectFieldInput.trim(),
                defaultHighwayId,
                laneFieldInput.trim(),
                parsedStartCh?.metres,
                parsedEndCh?.metres,
                isManuallyAdjusted,
                manuallyEditedFields,
                appendToKmlKmzChecked
            )
        } else {
            onApplyCalibration(
                manualRefInput.trim(),
                liveRawKmzChainage?.metres,
                parsedManualGpsPoint ?: currentGpsPoint,
                effectiveAlignment?.id
            )
        }
    }

    val configuration = LocalConfiguration.current
    val isLandscape = configuration.screenWidthDp > configuration.screenHeightDp
    val maxDialogWidth = if (isLandscape) 620.dp else 480.dp
    val maxDialogHeight = (configuration.screenHeightDp * 0.90f).dp.coerceIn(300.dp, 760.dp)

    Dialog(
        onDismissRequest = onDismiss,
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
                .padding(horizontal = 10.dp, vertical = 10.dp)
                .imePadding(),
            shape = RoundedCornerShape(18.dp),
            color = dialogColors.containerColor,
            border = BorderStroke(1.dp, dialogColors.borderColor),
            tonalElevation = 0.dp,
            shadowElevation = 0.dp
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // A. Compact Sticky Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = null,
                            tint = c.accent,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "KMZ Chainage Calibration",
                            style = MaterialTheme.typography.titleMedium,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = dialogColors.titleColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(40.dp)
                            .testTag("calibration_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close calibration dialog",
                            tint = dialogColors.textSecondaryColor,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                SmartFadeDivider()

                // Scrollable Main Workflow Body
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // B. KMZ File & Alignment
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = c.secondarySurface,
                        border = BorderStroke(1.dp, c.subtleSeparator)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Route,
                                    contentDescription = null,
                                    tint = c.accent,
                                    modifier = Modifier.size(16.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = activeRoute?.name ?: "No KMZ/KML Loaded",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = dialogColors.titleColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.testTag("calibration_alignment_name")
                                    )
                                    val subAlignText = when {
                                        activeRoute == null -> "Import a KMZ/KML alignment to calibrate"
                                        effectiveAlignment != null -> effectiveAlignment.name
                                        else -> activeRoute.fileName
                                    }
                                    Text(
                                        text = subAlignText,
                                        fontSize = 11.sp,
                                        color = dialogColors.textSecondaryColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                TextButton(
                                    onClick = onImportKmzClick,
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 36.dp)
                                        .testTag("calibration_import_kmz_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.FolderOpen,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = if (activeRoute == null) "Import KMZ" else "Change KMZ",
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }

                            if (activeRoute != null && activeRoute.alignments.size > 1) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    activeRoute.alignments.forEach { align ->
                                        val selected = align.id == effectiveAlignment?.id
                                        FilterChip(
                                            selected = selected,
                                            onClick = { onSelectAlignment(align.id) },
                                            leadingIcon = if (selected) {
                                                {
                                                    Icon(
                                                        imageVector = Icons.Default.Check,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(13.dp)
                                                    )
                                                }
                                            } else null,
                                            label = {
                                                Text(
                                                    text = align.name.ifBlank { align.id },
                                                    fontSize = 11.sp,
                                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            },
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = c.accent.copy(alpha = 0.18f),
                                                selectedLabelColor = c.accent,
                                                selectedLeadingIconColor = c.accent
                                            ),
                                            modifier = Modifier.height(30.dp)
                                        )
                                    }
                                }
                            }

                            if (isImportingRoute) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(13.dp),
                                        strokeWidth = 2.dp
                                    )
                                    Text(
                                        text = routeImportStatus ?: "Loading KMZ/KML...",
                                        fontSize = 11.sp,
                                        color = dialogColors.textSecondaryColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (!routeImportError.isNullOrBlank()) {
                                Text(
                                    text = routeImportError,
                                    fontSize = 11.sp,
                                    color = c.error
                                )
                            }
                        }
                    }

                    // Pending Imported KML/KMZ Calibrations Requiring Manual Verification
                    if (pendingImportedReviews.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = SmartCalibrationColors.ReferenceOrange.copy(alpha = 0.10f),
                            border = BorderStroke(1.dp, SmartCalibrationColors.ReferenceOrange.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("pending_imported_calibration_review_card")
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "Imported Calibrations Need Verification (${pendingImportedReviews.size})",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = SmartCalibrationColors.ReferenceOrange
                                )
                                pendingImportedReviews.forEach { (pendingCal, outcome) ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "${pendingCal.displayCode} · ${pendingCal.formattedBoundarySpan}",
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 11.sp,
                                                color = dialogColors.titleColor,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = outcome.reason,
                                                fontSize = 10.sp,
                                                color = dialogColors.textSecondaryColor,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        TextButton(
                                            onClick = { onApprovePendingReview(pendingCal) },
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                            modifier = Modifier.defaultMinSize(minHeight = 32.dp)
                                        ) {
                                            Text("Verify", color = SmartCalibrationColors.ActiveGreen, fontWeight = FontWeight.Bold, fontSize = 11.sp, maxLines = 1, softWrap = false)
                                        }
                                        TextButton(
                                            onClick = { onDismissPendingReview(pendingCal.id) },
                                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                            modifier = Modifier.defaultMinSize(minHeight = 32.dp)
                                        ) {
                                            Text("Ignore", color = dialogColors.textSecondaryColor, fontSize = 11.sp, maxLines = 1, softWrap = false)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // C. Smart Calibration Suggestion (Compact Strip)
                    SmartCalibrationSuggestionCard(
                        suggestion = effectiveSuggestion,
                        onQuickFillSuggestedReference = { suggestedChainageText ->
                            manualRefInput = suggestedChainageText
                        }
                    )

                    // D. Original KMZ/KML Chainage
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = c.secondarySurface,
                        border = BorderStroke(1.dp, c.subtleSeparator)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 10.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "Original KMZ/KML Chainage",
                                        fontSize = 11.sp,
                                        color = dialogColors.textSecondaryColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(5.dp),
                                        color = c.accent.copy(alpha = 0.14f)
                                    ) {
                                        Text(
                                            text = effectiveSuggestion.parallelOffset.formattedBadge,
                                            fontSize = 10.sp,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.Bold,
                                            color = c.accent,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier
                                                .padding(horizontal = 6.dp, vertical = 1.5.dp)
                                                .testTag("calibration_lateral_offset_chip")
                                        )
                                    }
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = liveRawKmzChainage?.format() ?: "--+---",
                                        fontSize = 20.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        color = dialogColors.titleColor,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.testTag("calibration_original_chainage_text")
                                    )
                                    val gpsLine = gpsSnapshotStatus ?: when {
                                        currentGpsPoint == null -> "Waiting for GPS"
                                        liveRawKmzChainage == null -> "GPS ±${currentGpsAccuracy.toInt()}m (off alignment)"
                                        else -> "GPS ±${String.format(Locale.US, "%.1f", currentGpsAccuracy)}m · ${effectiveSuggestion.parallelOffset.formattedPositionLabel}"
                                    }
                                    Text(
                                        text = gpsLine,
                                        fontSize = 10.5.sp,
                                        color = dialogColors.textSecondaryColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                            IconButton(
                                onClick = {
                                    gpsSnapshotStatus = if (currentGpsPoint != null) {
                                        "GPS refreshed (±${currentGpsAccuracy.toInt()}m)"
                                    } else {
                                        "Requesting live GPS..."
                                    }
                                    onCaptureGpsClick()
                                },
                                modifier = Modifier
                                    .size(40.dp)
                                    .testTag("calibration_gps_capture_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.MyLocation,
                                    contentDescription = "Refresh GPS location for reference chainage",
                                    tint = c.accent,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }

                    // E. Verified Reference Chainage
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        OutlinedTextField(
                            value = manualRefInput,
                            onValueChange = { manualRefInput = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("calibration_manual_reference_input"),
                            label = { Text("Verified Reference Chainage", fontSize = 12.sp) },
                            placeholder = { Text("e.g. 170+000") },
                            singleLine = true,
                            isError = parseError != null && manualRefInput.isNotBlank(),
                            supportingText = if (parseError != null && manualRefInput.isNotBlank()) {
                                { Text(parseError, color = c.error, fontSize = 11.sp) }
                            } else {
                                {
                                    val previewStr = if (parsedManualRef != null && liveRawKmzChainage != null && previewOffsetMetres != null) {
                                        val sign = if (previewOffsetMetres >= 0L) "+$previewOffsetMetres m" else "$previewOffsetMetres m"
                                        val spanText = if (startChainageInput.isNotBlank() && endChainageInput.isNotBlank()) {
                                            "$startChainageInput – $endChainageInput"
                                        } else "±2.5 km"
                                        "Corrected: ${previewCorrectedChainage?.format()} · Offset $sign · Range $spanText"
                                    } else {
                                        "Auto coverage: ±2.5 km (5 km total)"
                                    }
                                    Text(
                                        text = previewStr,
                                        fontSize = 11.sp,
                                        color = dialogColors.textSecondaryColor,
                                        maxLines = 2,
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
                                onDone = {
                                    if (canApply) submitCalibration()
                                }
                            ),
                            colors = ctecsBorderlessInputColors(),
                            shape = RoundedCornerShape(12.dp)
                        )
                    }

                    // F. Calibration Actions (Primary + Compact Secondary Utility Strip)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = { submitCalibration() },
                            enabled = canApply,
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = c.accent,
                                contentColor = c.onAccent
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 42.dp)
                                .testTag("calibration_apply_button")
                        ) {
                            Text(
                                text = "Apply Calibration",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        OutlinedButton(
                            onClick = {
                                manualRefInput = ""
                                startChainageInput = ""
                                endChainageInput = ""
                                manuallyEditedFields = emptySet()
                                onResetCalibration(effectiveAlignment?.id)
                            },
                            enabled = activeCalibration != null || effectiveCalibrationList.isNotEmpty(),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            border = BorderStroke(1.dp, dialogColors.borderColor),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 42.dp)
                                .testTag("calibration_reset_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.RestartAlt,
                                contentDescription = "Reset calibration",
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Reset",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }

                    // Compact Secondary Actions: Row 1 (Edit Fields + Force Refresh), Row 2 (Save KML/KMZ + Export)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = { showAdvancedAutoFields = !showAdvancedAutoFields },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(9.dp),
                            border = BorderStroke(
                                1.dp,
                                if (showAdvancedAutoFields || isManuallyAdjusted) c.accent.copy(alpha = 0.6f) else dialogColors.borderColor
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 36.dp)
                                .testTag("calibration_toggle_editable_fields_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = if (showAdvancedAutoFields) "Hide Fields" else "Edit Fields",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }

                        OutlinedButton(
                            onClick = onForceRefreshAll,
                            enabled = !smartRefreshStatus.isInProgress,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(9.dp),
                            border = BorderStroke(1.dp, dialogColors.borderColor),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 36.dp)
                                .testTag("calibration_force_refresh_all_button")
                        ) {
                            if (smartRefreshStatus.isInProgress) {
                                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                            } else {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(14.dp))
                            }
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = "Force Refresh",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }

                    if (activeRoute != null && effectiveCalibrationList.isNotEmpty()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = onAppendAllToKmlKmz,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                shape = RoundedCornerShape(9.dp),
                                border = BorderStroke(1.dp, dialogColors.borderColor),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 36.dp)
                                    .testTag("calibration_save_kml_button")
                            ) {
                                Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = "Save KML/KMZ",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }

                            OutlinedButton(
                                onClick = onExportCalibratedRouteClick,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                shape = RoundedCornerShape(9.dp),
                                border = BorderStroke(1.dp, c.accent.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 36.dp)
                                    .testTag("calibration_export_kml_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.FileDownload,
                                    contentDescription = "Export calibrated KML/KMZ file",
                                    tint = c.accent,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Export",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = c.accent,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }

                    // Compact KML/KMZ Append Option & Collapsible Auto-Filled Editable Fields
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = c.secondarySurface,
                        border = BorderStroke(
                            1.dp,
                            if (isManuallyAdjusted) SmartCalibrationColors.ReferenceOrange.copy(alpha = 0.5f) else c.subtleSeparator
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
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
                                        .size(32.dp)
                                        .testTag("calibration_append_kml_checkbox")
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Append to Project KML/KMZ File",
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = dialogColors.titleColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${calibrationCodeInput.ifBlank { nextAutoCode }} · Range ${startChainageInput.ifBlank { "--" }} – ${endChainageInput.ifBlank { "--" }}",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 10.sp,
                                        color = dialogColors.textSecondaryColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (isManuallyAdjusted) {
                                    Surface(
                                        shape = RoundedCornerShape(5.dp),
                                        color = SmartCalibrationColors.ReferenceOrange.copy(alpha = 0.16f)
                                    ) {
                                        Text(
                                            text = "Edited",
                                            fontSize = 9.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = SmartCalibrationColors.ReferenceOrange,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier
                                                .padding(horizontal = 5.dp, vertical = 2.dp)
                                                .testTag("calibration_manually_adjusted_badge")
                                        )
                                    }
                                    TextButton(
                                        onClick = {
                                            manuallyEditedFields = emptySet()
                                            calibrationCodeInput = nextAutoCode
                                            parsedManualRef?.let { ref ->
                                                startChainageInput = Chainage((ref.metres - 2500L).coerceAtLeast(0L)).format()
                                                endChainageInput = Chainage(ref.metres + 2500L).format()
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
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 30.dp)
                                            .testTag("calibration_reset_to_auto_button")
                                    ) {
                                        Text("Auto", fontSize = 10.5.sp, fontWeight = FontWeight.Bold, color = c.accent, maxLines = 1, softWrap = false)
                                    }
                                }
                            }

                            AnimatedVisibility(visible = showAdvancedAutoFields) {
                                Column(
                                    modifier = Modifier.padding(top = 2.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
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
                                            label = { Text("Calibration ID", fontSize = 11.sp) },
                                            singleLine = true,
                                            colors = ctecsBorderlessInputColors(),
                                            shape = RoundedCornerShape(10.dp),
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
                                            label = { Text("Lane / Direction", fontSize = 11.sp) },
                                            singleLine = true,
                                            colors = ctecsBorderlessInputColors(),
                                            shape = RoundedCornerShape(10.dp),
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
                                            label = { Text("Start (-2.5 KM)", fontSize = 11.sp) },
                                            singleLine = true,
                                            isError = startChError != null || rangeOrderError != null,
                                            colors = ctecsBorderlessInputColors(),
                                            shape = RoundedCornerShape(10.dp),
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
                                            label = { Text("End (+2.5 KM)", fontSize = 11.sp) },
                                            singleLine = true,
                                            isError = endChError != null || rangeOrderError != null,
                                            colors = ctecsBorderlessInputColors(),
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("calibration_end_chainage_input")
                                        )
                                    }

                                    if (rangeOrderError != null) {
                                        Text(text = rangeOrderError, color = c.error, fontSize = 10.5.sp)
                                    }

                                    OutlinedTextField(
                                        value = projectFieldInput,
                                        onValueChange = {
                                            projectFieldInput = it
                                            manuallyEditedFields = manuallyEditedFields + "projectId"
                                        },
                                        label = { Text("Project / Highway", fontSize = 11.sp) },
                                        singleLine = true,
                                        colors = ctecsBorderlessInputColors(),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("calibration_project_input")
                                    )

                                    Text(
                                        text = if (hasVerifiedLiveGps) {
                                            "Verified GPS Coordinates (±${String.format(Locale.US, "%.1f", currentGpsAccuracy)}m)"
                                        } else {
                                            "GPS Coordinates (Unverified — enter manually if known)"
                                        },
                                        fontSize = 10.sp,
                                        color = if (hasVerifiedLiveGps) SmartCalibrationColors.ActiveGreen else c.warning,
                                        fontWeight = FontWeight.SemiBold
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
                                            label = { Text("Latitude", fontSize = 11.sp) },
                                            singleLine = true,
                                            colors = ctecsBorderlessInputColors(),
                                            shape = RoundedCornerShape(10.dp),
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
                                            label = { Text("Longitude", fontSize = 11.sp) },
                                            singleLine = true,
                                            colors = ctecsBorderlessInputColors(),
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("calibration_gps_lng_input")
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (smartRefreshStatus.stage != SmartRefreshStage.IDLE) {
                        val stageColor = when (smartRefreshStatus.stage) {
                            SmartRefreshStage.COMPLETED -> SmartCalibrationColors.ActiveGreen
                            SmartRefreshStage.FAILED_RETAINED -> c.error
                            else -> SmartCalibrationColors.SavedCyan
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = stageColor.copy(alpha = 0.12f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = smartRefreshStatus.displayLabel,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = stageColor,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }

                    // G. Compact Calibration Status Panel (Zero Overlap)
                    val resolvedActiveCal = liveEval?.calibration ?: activeCalibration
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = statusColor.copy(alpha = 0.09f),
                        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.28f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("calibration_status_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = when (coverageStatus) {
                                            KmzCalibrationCoverageStatus.ACTIVE_WITHIN_RANGE -> Icons.Default.CheckCircle
                                            KmzCalibrationCoverageStatus.NOT_CALIBRATED -> Icons.Default.Tune
                                            else -> Icons.Default.Warning
                                        },
                                        contentDescription = null,
                                        tint = statusColor,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = coverageStatus.shortLabel,
                                        fontSize = 12.sp,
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
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = statusColor.copy(alpha = 0.16f)
                                ) {
                                    Text(
                                        text = "Offset $offsetLabel",
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 11.sp,
                                        color = statusColor,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier
                                            .padding(horizontal = 7.dp, vertical = 3.dp)
                                            .testTag("calibration_offset_text")
                                    )
                                }
                            }

                            if (resolvedActiveCal != null) {
                                val distFromRefM = liveEval?.distanceFromAnchorMetres
                                val coverageRadiusM = resolvedActiveCal.coverageRadiusMetres.takeIf { it.isFinite() && it > 0.0 }
                                    ?: KmzManualCalibration.DEFAULT_COVERAGE_RADIUS_METRES
                                val remainingM = distFromRefM?.let { (coverageRadiusM - it).coerceAtLeast(0.0).roundToLong() }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "${resolvedActiveCal.displayCode} · Ref ${resolvedActiveCal.manualReferenceChainage.format()}",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = dialogColors.titleColor,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                    if (distFromRefM != null && remainingM != null) {
                                        Text(
                                            text = "${distFromRefM.roundToLong()} m from ref · ${remainingM} m left",
                                            fontSize = 11.sp,
                                            color = dialogColors.textSecondaryColor,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("calibration_remaining_coverage_text")
                                        )
                                    }
                                }
                            }

                            Text(
                                text = liveEval?.statusMessage ?: coverageStatus.detailLabel,
                                fontSize = 10.5.sp,
                                color = dialogColors.textSecondaryColor,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    // H. Animated Centerline & Parallel Offset Map
                    SmartAnimatedAlignmentTrack(
                        activeRoute = activeRoute,
                        effectiveAlignment = effectiveAlignment,
                        matchResult = matchResult,
                        currentGpsPoint = currentGpsPoint,
                        currentGpsAccuracy = currentGpsAccuracy,
                        speedMps = currentSpeedMps,
                        calibrations = effectiveCalibrationList,
                        activeCalibration = resolvedActiveCal
                    )

                    // 1. Smart Calibration Chainage List (Compact Cards, Smooth Scrolling)
                    SmartCalibrationChainageListSection(
                        calibrations = effectiveCalibrationList,
                        activeRoute = activeRoute,
                        activeAlignmentId = effectiveAlignment?.id,
                        currentDistanceAlongMetres = matchResult.distanceAlongAlignmentMetres
                            .takeIf { matchResult.confidence != MatchConfidence.NO_MATCH },
                        activeCalibrationId = resolvedActiveCal?.id,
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
                        text = "Smart Calibration Suggestion",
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
    modifier: Modifier = Modifier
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
                text = "Smart Calibration Chainage List (${calibrations.size})",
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
                val recordStatus = remember(cal, activeRoute, activeAlignmentId, currentDistanceAlongMetres, activeCalibrationId) {
                    KmzCalibrationEngine.evaluateRecordStatus(
                        calibration = cal,
                        routeData = activeRoute,
                        activeAlignmentId = activeAlignmentId,
                        currentDistanceAlongMetres = currentDistanceAlongMetres,
                        activeCalibrationId = activeCalibrationId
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
                                text = "${cal.displayCode} · Ref ${cal.manualReferenceChainage.format()}",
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
                                        contentDescription = "Edit calibration reference ${cal.manualReferenceChainage.format()}",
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
                                        contentDescription = "Delete calibration reference ${cal.manualReferenceChainage.format()}",
                                        tint = c.error,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }
                        }

                        // Row 3: Original KMZ/KML Chainage & Alignment
                        val alignmentLabel = cal.alignmentName.ifBlank { cal.routeFileName.ifBlank { cal.routeId } }
                        Text(
                            text = "Original KMZ/KML: ${cal.originalKmzChainage.format()} · $alignmentLabel",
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
        mutableStateOf(calibration.manualReferenceChainage.format())
    }
    var origRefText by rememberSaveable(calibration.id) {
        mutableStateOf(calibration.originalKmzChainage.format())
    }
    var useCurrentLiveGps by rememberSaveable(calibration.id) {
        mutableStateOf(false)
    }

    val (parsedManual, manualErr) = remember(manualRefText) {
        KmzCalibrationEngine.parseManualReferenceChainage(manualRefText)
    }
    val (parsedOrig, origErr) = remember(origRefText) {
        KmzCalibrationEngine.parseManualReferenceChainage(origRefText)
    }

    val recalculatedOffset = remember(parsedManual, parsedOrig) {
        if (parsedManual != null && parsedOrig != null) {
            parsedManual.metres - parsedOrig.metres
        } else null
    }

    val canSave = parsedManual != null && manualErr == null && parsedOrig != null && origErr == null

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

                val offsetFormatted = recalculatedOffset?.let {
                    if (it >= 0L) "+$it m" else "$it m"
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
                    text = "Delete ${calibration.displayCode} (${calibration.manualReferenceChainage.format()}, Range ${calibration.formattedBoundarySpan}, Offset ${calibration.formattedOffset})? " +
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
    val badgeColor = when {
        validationStatus == KmzCalibrationCoverageStatus.OUTSIDE_2KM_RANGE.name ||
            validationStatus == KmzCalibrationCoverageStatus.ALIGNMENT_MISMATCH.name ||
            validationStatus == KmzCalibrationCoverageStatus.GPS_UNAVAILABLE.name -> c.warning
        source == ChainageSource.MANUAL -> c.error
        source == ChainageSource.CUSTOM_CORRECTION -> c.accentSecondary
        source == ChainageSource.KMZ -> c.success
        else -> c.textSecondary
    }
    val label = when {
        validationStatus == KmzCalibrationCoverageStatus.OUTSIDE_2KM_RANGE.name -> "OUTSIDE 2.5KM"
        validationStatus == KmzCalibrationCoverageStatus.ALIGNMENT_MISMATCH.name -> "ALIGN CHANGED"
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
