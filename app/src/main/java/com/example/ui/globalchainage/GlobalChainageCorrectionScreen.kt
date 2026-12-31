package com.example.ui.globalchainage

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.example.globalchainage.AlignmentDirection
import com.example.globalchainage.AlignmentPreviewStation
import com.example.globalchainage.CentrelineGenerator
import com.example.globalchainage.CentrelineResult
import com.example.globalchainage.ChainageCorrectionMethod
import com.example.globalchainage.ChainageGenerationConfig
import com.example.globalchainage.ChainageIntervalPreset
import com.example.globalchainage.ConversionHistoryRecord
import com.example.globalchainage.ConvertedAlignmentResult
import com.example.globalchainage.ConverterPrimaryMode
import com.example.globalchainage.CorrectionReferencePoint
import com.example.globalchainage.ExportedAlignmentArtifact
import com.example.globalchainage.ExtrapolationRule
import com.example.globalchainage.GlobalChainageCorrectionEngine
import com.example.globalchainage.GlobalCorrectionHistoryRepository
import com.example.globalchainage.GlobalCorrectionModel
import com.example.globalchainage.GlobalExportFormat
import com.example.globalchainage.GlobalKmlKmzExporter
import com.example.globalchainage.GlobalKmlKmzParser
import com.example.globalchainage.ImportedAlignmentPackage
import com.example.globalchainage.ReferenceLocationSource
import com.example.globalchainage.ValidationRangeConfig
import com.example.globalchainage.ValidationRangePreset
import com.example.globalchainage.formatFileSizeReadable
import com.example.globalchainage.formatLengthKmReadable
import com.example.globalchainage.formatSignedMetres
import com.example.location.LocationState
import com.example.model.Chainage
import com.example.model.ManagedProject
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.PencilRulerOrientation
import com.example.ui.theme.PencilScaleRuler
import com.example.ui.theme.PencilStrokeStyle
import com.example.ui.theme.pencilDraftingSheetBackground
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToLong

private data class PendingSaveRequest(
    val format: GlobalExportFormat,
    val result: ConvertedAlignmentResult,
    val suggestedFileName: String,
    val isDirectSingleCentreline: Boolean
)

/**
 * Minimalist KMZ / KML Converter & Global Chainage Correction screen.
 *
 * Workflow:
 *   Upload KMZ/KML -> Convert OR Chainage Correction (Live Location / Manual) -> Preview -> Save
 */
@Composable
fun GlobalChainageCorrectionScreen(
    locationState: LocationState,
    activeProject: ManagedProject?,
    onBack: () -> Unit,
    onImportIntoActiveProject: ((File, String, (Boolean, String) -> Unit) -> Unit)? = null,
    initialPackage: ImportedAlignmentPackage? = null,
    pendingFile: File? = null,
    pendingFileName: String? = null,
    onPendingFileConsumed: () -> Unit = {}
) {
    val context = LocalContext.current
    val colors = CtecsTheme.colors
    val scope = rememberCoroutineScope()
    val historyRepo = remember(context) { GlobalCorrectionHistoryRepository(context) }

    // View toggle: 0 = Converter, 1 = History
    var activeTab by remember { mutableIntStateOf(0) }

    // Core alignment state
    var importedPackage by remember { mutableStateOf(initialPackage) }
    var centreline by remember {
        mutableStateOf(
            initialPackage?.let { pkg ->
                runCatching { CentrelineGenerator.approveCentreline(CentrelineGenerator.generateCentreline(pkg)) }.getOrNull()
            }
        )
    }

    // Two primary modes: Convert vs Chainage Correction
    var primaryMode by remember { mutableStateOf(ConverterPrimaryMode.DIRECT_EXPORT) }
    var correctionMethod by remember { mutableStateOf(ChainageCorrectionMethod.LOCATION_BASED) }

    // Convert mode state
    var intervalPreset by remember { mutableStateOf(ChainageIntervalPreset.PRESERVE_EXISTING) }

    // Live Location correction state
    var liveMatch by remember { mutableStateOf<GlobalChainageCorrectionEngine.CoordinateMatchResult?>(null) }
    var liveActualInput by remember { mutableStateOf("") }
    var liveReferences by remember { mutableStateOf<List<CorrectionReferencePoint>>(emptyList()) }

    // Manual correction state (ONLY 2 inputs: Original KMZ Chainage & Corrected / Actual Chainage)
    var manualOriginalInput by remember { mutableStateOf(initialPackage?.existingStartChainage?.format().orEmpty()) }
    var manualCorrectedInput by remember { mutableStateOf("") }

    // Calibration range selection (shared cleanly across Live Location & Manual)
    var selectedRangePreset by remember { mutableStateOf(ValidationRangePreset.ENTIRE_ALIGNMENT) }
    var customRangeStartInput by remember { mutableStateOf("") }
    var customRangeEndInput by remember { mutableStateOf("") }

    // Applied correction result & history
    var appliedCorrectionResult by remember { mutableStateOf<ConvertedAlignmentResult?>(null) }
    var activeHistoryRecordId by remember { mutableStateOf<String?>(null) }
    var historyRecords by remember { mutableStateOf(historyRepo.loadHistory()) }

    // Confirmation dialog
    var showApplyConfirmDialog by remember { mutableStateOf(false) }

    // Processing, progress, error, retry & save feedback state
    var isProcessing by remember { mutableStateOf(false) }
    var processingStage by remember { mutableStateOf("") }
    var processingPercent by remember { mutableIntStateOf(0) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var lastRetryAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var savedBannerArtifact by remember { mutableStateOf<ExportedAlignmentArtifact?>(null) }
    var pendingSaveRequest by remember { mutableStateOf<PendingSaveRequest?>(null) }
    var projectImportStatus by remember { mutableStateOf<String?>(null) }

    var activeJob by remember { mutableStateOf<Job?>(null) }
    var activeCancelFlag by remember { mutableStateOf<AtomicBoolean?>(null) }

    val animatedProgress by animateFloatAsState(
        targetValue = (processingPercent.coerceIn(0, 100)) / 100f,
        animationSpec = tween(durationMillis = 220),
        label = "converter_progress"
    )

    fun resetSessionForNewFile(pkg: ImportedAlignmentPackage?, cl: CentrelineResult?) {
        importedPackage = pkg
        centreline = cl
        intervalPreset = ChainageIntervalPreset.PRESERVE_EXISTING
        liveMatch = null
        liveActualInput = ""
        liveReferences = emptyList()
        manualOriginalInput = pkg?.existingStartChainage?.format().orEmpty()
        manualCorrectedInput = ""
        selectedRangePreset = ValidationRangePreset.ENTIRE_ALIGNMENT
        customRangeStartInput = pkg?.existingStartChainage?.format().orEmpty()
        customRangeEndInput = pkg?.existingEndChainage?.format().orEmpty()
        appliedCorrectionResult = null
        activeHistoryRecordId = null
        savedBannerArtifact = null
        projectImportStatus = null
        errorMessage = null
        lastRetryAction = null
    }

    fun cancelActiveProcessing() {
        activeCancelFlag?.set(true)
        activeJob?.cancel()
        activeJob = null
        activeCancelFlag = null
        isProcessing = false
        processingStage = ""
        processingPercent = 0
    }

    fun runImportFromFile(file: File, displayName: String) {
        cancelActiveProcessing()
        val cancelFlag = AtomicBoolean(false)
        activeCancelFlag = cancelFlag
        isProcessing = true
        processingStage = "Reading $displayName"
        processingPercent = 12
        errorMessage = null
        savedBannerArtifact = null
        lastRetryAction = { runImportFromFile(file, displayName) }

        activeJob = scope.launch {
            try {
                val parsed = withContext(Dispatchers.IO) {
                    GlobalKmlKmzParser.parseFile(
                        file = file,
                        fileName = displayName,
                        onProgress = { msg, pct ->
                            val scaled = (10 + pct * 0.65f).toInt().coerceIn(10, 75)
                            processingPercent = scaled
                            processingStage = msg
                        },
                        isCancelled = { cancelFlag.get() }
                    )
                }
                if (cancelFlag.get()) return@launch
                parsed.onSuccess { pkg ->
                    processingPercent = 82
                    processingStage = "Building single centreline"
                    val cl = withContext(Dispatchers.Default) {
                        CentrelineGenerator.approveCentreline(CentrelineGenerator.generateCentreline(pkg))
                    }
                    if (cancelFlag.get()) return@launch
                    processingPercent = 100
                    processingStage = "Ready"
                    resetSessionForNewFile(pkg, cl)
                    if (cl.points.size < 2) {
                        errorMessage = "Could not extract a continuous road centreline from this file."
                    }
                }.onFailure { err ->
                    if (err !is CancellationException) {
                        errorMessage = err.message ?: "Unable to read KMZ / KML file."
                    }
                }
            } catch (_: CancellationException) {
                // Cancelled cleanly by user
            } catch (e: Exception) {
                errorMessage = e.message ?: "Unable to process KMZ / KML file."
            } finally {
                isProcessing = false
                activeJob = null
                activeCancelFlag = null
            }
        }
    }

    fun runImportFromUri(uri: Uri) {
        val displayName = resolveDisplayName(context, uri) ?: "alignment.kmz"
        cancelActiveProcessing()
        val cancelFlag = AtomicBoolean(false)
        activeCancelFlag = cancelFlag
        isProcessing = true
        processingStage = "Loading $displayName"
        processingPercent = 6
        errorMessage = null
        savedBannerArtifact = null
        lastRetryAction = { runImportFromUri(uri) }

        activeJob = scope.launch {
            try {
                val tempFile = withContext(Dispatchers.IO) {
                    val cacheDir = File(context.cacheDir, "gcc_imports").apply { mkdirs() }
                    val safeName = displayName.replace(Regex("[^A-Za-z0-9._\\-]"), "_")
                    val dst = File(cacheDir, "${System.currentTimeMillis()}_$safeName")
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(dst).use { output ->
                            val buf = ByteArray(16 * 1024)
                            while (true) {
                                if (cancelFlag.get()) throw CancellationException("Cancelled")
                                val read = input.read(buf)
                                if (read <= 0) break
                                output.write(buf, 0, read)
                            }
                        }
                    } ?: throw IllegalStateException("Could not open selected file.")
                    dst
                }
                if (cancelFlag.get()) return@launch

                val parsed = withContext(Dispatchers.IO) {
                    GlobalKmlKmzParser.parseFile(
                        file = tempFile,
                        fileName = displayName,
                        onProgress = { msg, pct ->
                            val scaled = (14 + pct * 0.62f).toInt().coerceIn(14, 76)
                            processingPercent = scaled
                            processingStage = msg
                        },
                        isCancelled = { cancelFlag.get() }
                    )
                }
                if (cancelFlag.get()) return@launch
                parsed.onSuccess { pkg ->
                    processingPercent = 85
                    processingStage = "Building single centreline"
                    val cl = withContext(Dispatchers.Default) {
                        CentrelineGenerator.approveCentreline(CentrelineGenerator.generateCentreline(pkg))
                    }
                    if (cancelFlag.get()) return@launch
                    processingPercent = 100
                    processingStage = "Ready"
                    resetSessionForNewFile(pkg, cl)
                    if (cl.points.size < 2) {
                        errorMessage = "Could not extract a continuous road centreline from this file."
                    }
                }.onFailure { err ->
                    if (err !is CancellationException) {
                        errorMessage = err.message ?: "Unable to read KMZ / KML file."
                    }
                }
            } catch (_: CancellationException) {
                // Cancelled cleanly
            } catch (e: Exception) {
                errorMessage = e.message ?: "Unable to load selected file."
            } finally {
                isProcessing = false
                activeJob = null
                activeCancelFlag = null
            }
        }
    }

    // Consume pending file passed from Project Import fallback
    LaunchedEffect(pendingFile) {
        if (pendingFile != null && pendingFile.exists()) {
            val name = pendingFileName?.takeIf { it.isNotBlank() } ?: pendingFile.name
            onPendingFileConsumed()
            runImportFromFile(pendingFile, name)
        }
    }

    // Auto-match Live GPS when switching into Live Location mode with a valid fix
    LaunchedEffect(importedPackage?.id, centreline?.id, primaryMode, correctionMethod, locationState.point) {
        val pkg = importedPackage
        val cl = centreline
        val pt = locationState.point
        if (pkg != null && cl != null && cl.points.size >= 2 &&
            primaryMode == ConverterPrimaryMode.CHAINAGE_CORRECTION &&
            correctionMethod == ChainageCorrectionMethod.LOCATION_BASED &&
            pt != null && liveMatch == null
        ) {
            liveMatch = GlobalChainageCorrectionEngine.matchCoordinateToAlignment(pkg, cl, pt)
        }
    }

    // Compute live Convert preview result cleanly
    val convertPreviewResult: ConvertedAlignmentResult? = remember(importedPackage, centreline, intervalPreset) {
        val pkg = importedPackage ?: return@remember null
        val cl = centreline ?: return@remember null
        if (cl.points.size < 2) return@remember null
        val identity = GlobalChainageCorrectionEngine.buildIdentitySingleCentrelineModel(cl) ?: return@remember null
        val cfg = ChainageGenerationConfig(
            intervalPreset = intervalPreset,
            direction = cl.direction,
            cleanSingleCentrelineOnly = true
        )
        GlobalChainageCorrectionEngine.applyGlobalCorrection(
            pkg = pkg,
            centreline = cl,
            model = identity,
            allowReapplyOnPreviouslyCorrectedFile = true,
            chainageConfig = cfg
        ).getOrNull()
    }

    // Range configuration built from user selection
    val customStartParsed = remember(customRangeStartInput) {
        GlobalChainageCorrectionEngine.parseFlexibleChainageMetres(customRangeStartInput)?.metres
    }
    val customEndParsed = remember(customRangeEndInput) {
        GlobalChainageCorrectionEngine.parseFlexibleChainageMetres(customRangeEndInput)?.metres
    }

    // Manual inputs parsed live
    val manualOriginalParsed = remember(manualOriginalInput) {
        GlobalChainageCorrectionEngine.parseFlexibleChainageMetres(manualOriginalInput)?.metres
    }
    val manualCorrectedParsed = remember(manualCorrectedInput) {
        GlobalChainageCorrectionEngine.parseFlexibleChainageMetres(manualCorrectedInput)?.metres
    }
    val manualOffsetMetres: Long? = remember(manualOriginalParsed, manualCorrectedParsed) {
        if (manualOriginalParsed != null && manualCorrectedParsed != null) {
            manualCorrectedParsed - manualOriginalParsed
        } else {
            null
        }
    }

    // Live Location input parsed live
    val liveActualParsed = remember(liveActualInput) {
        GlobalChainageCorrectionEngine.parseFlexibleChainageMetres(liveActualInput)?.metres
    }
    val livePendingOffsetMetres: Long? = remember(liveMatch, liveActualParsed) {
        val match = liveMatch
        val actual = liveActualParsed
        if (match != null && actual != null) {
            actual - match.existingFileChainageMetres
        } else {
            null
        }
    }

    // Active range config (anchored on current live GPS match or manual original chainage)
    val rangeConfig = remember(
        selectedRangePreset,
        customStartParsed,
        customEndParsed,
        correctionMethod,
        liveMatch,
        liveReferences
    ) {
        val centerDist = when (correctionMethod) {
            ChainageCorrectionMethod.LOCATION_BASED ->
                liveMatch?.distanceAlongCentrelineMetres
                    ?: liveReferences.map { it.distanceAlongCentrelineMetres }.takeIf { it.isNotEmpty() }?.average()
            ChainageCorrectionMethod.MANUAL_GLOBAL -> null
        }
        ValidationRangeConfig(
            preset = selectedRangePreset,
            customStartExistingMetres = customStartParsed,
            customEndExistingMetres = customEndParsed,
            centerDistanceAlongMetres = centerDist
        )
    }

    // Build effective calibration model (with range scope applied)
    val activeCorrectionModel: GlobalCorrectionModel? = remember(
        importedPackage,
        centreline,
        correctionMethod,
        manualOriginalParsed,
        manualCorrectedParsed,
        liveMatch,
        liveActualParsed,
        liveReferences,
        rangeConfig,
        locationState.accuracy
    ) {
        val pkg = importedPackage ?: return@remember null
        val cl = centreline ?: return@remember null
        if (cl.points.size < 2) return@remember null

        val baseModel: GlobalCorrectionModel? = when (correctionMethod) {
            ChainageCorrectionMethod.MANUAL_GLOBAL -> {
                val orig = manualOriginalParsed ?: return@remember null
                val corr = manualCorrectedParsed ?: return@remember null
                GlobalChainageCorrectionEngine.buildManualGlobalModel(
                    pkg = pkg,
                    centreline = cl,
                    existingChainageMetres = orig,
                    actualChainageMetres = corr,
                    isApprovedByUser = true
                )
            }
            ChainageCorrectionMethod.LOCATION_BASED -> {
                val effectiveRefs = buildList {
                    addAll(liveReferences)
                    val match = liveMatch
                    val actual = liveActualParsed
                    if (match != null && actual != null) {
                        val duplicate = liveReferences.any {
                            kotlin.math.abs(it.distanceAlongCentrelineMetres - match.distanceAlongCentrelineMetres) < 5.0 &&
                                it.actualSiteChainageMetres == actual
                        }
                        if (!duplicate) {
                            add(
                                GlobalChainageCorrectionEngine.createReferencePoint(
                                    pkg = pkg,
                                    centreline = cl,
                                    latitude = match.inputPoint.latitude,
                                    longitude = match.inputPoint.longitude,
                                    gpsAccuracyMetres = locationState.accuracy,
                                    locationSource = ReferenceLocationSource.LIVE_GPS,
                                    actualSiteChainageMetres = actual,
                                    label = "Point ${liveReferences.size + 1}"
                                )
                            )
                        }
                    }
                }
                if (effectiveRefs.isEmpty()) return@remember null
                GlobalChainageCorrectionEngine.buildGlobalModel(
                    pkg = pkg,
                    centreline = cl,
                    references = effectiveRefs,
                    extrapolationRule = ExtrapolationRule.HOLD_NEAREST_ENDPOINT,
                    isApprovedByUser = true
                )
            }
        }
        val anchorChainage = if (correctionMethod == ChainageCorrectionMethod.MANUAL_GLOBAL) {
            manualOriginalParsed
        } else {
            null
        }
        baseModel?.let {
            GlobalChainageCorrectionEngine.applyRangeScopeToModel(
                pkg = pkg,
                centreline = cl,
                model = it,
                rangeConfig = rangeConfig,
                anchorChainageMetres = anchorChainage
            )
        }
    }

    // Resolved range bounds + calibration length for preview
    val activeRangeBounds: Triple<Double, Double, String>? = remember(
        importedPackage,
        centreline,
        rangeConfig,
        liveReferences,
        correctionMethod,
        manualOriginalParsed
    ) {
        val pkg = importedPackage ?: return@remember null
        val cl = centreline ?: return@remember null
        if (cl.points.size < 2) return@remember null
        GlobalChainageCorrectionEngine.resolveRangeBounds(
            pkg = pkg,
            centreline = cl,
            references = liveReferences,
            config = rangeConfig,
            anchorChainageMetres = if (correctionMethod == ChainageCorrectionMethod.MANUAL_GLOBAL) manualOriginalParsed else null
        )
    }

    // Preview stations before applying correction
    val previewStations: List<AlignmentPreviewStation> = remember(importedPackage, centreline, activeCorrectionModel) {
        val pkg = importedPackage ?: return@remember emptyList()
        val cl = centreline ?: return@remember emptyList()
        val model = activeCorrectionModel ?: return@remember emptyList()
        GlobalChainageCorrectionEngine.buildAlignmentPreviewStations(
            pkg = pkg,
            centreline = cl,
            model = model,
            maxStations = 6
        )
    }

    // Helper: persist history entry
    fun ensureHistorySaved(result: ConvertedAlignmentResult, modelLabel: String, offsetLabel: String): String {
        val existingId = activeHistoryRecordId
        if (existingId != null) return existingId
        val recordId = result.id
        val rec = ConversionHistoryRecord(
            id = recordId,
            originalFileName = result.originalFileName,
            convertedFileName = result.baseOutputName,
            existingRangeLabel = "${result.originalStartChainage.format()} → ${result.originalEndChainage.format()}",
            correctedRangeLabel = "${result.correctedStartChainage.format()} → ${result.correctedEndChainage.format()}",
            modelTypeLabel = modelLabel,
            offsetSummary = offsetLabel,
            validationRangeLabel = result.model.appliedRangeLabel,
            centrelineStatus = result.centreline.sourceType.label,
            averageGpsAccuracyMetres = result.model.sortedVerifiedReferences
                .mapNotNull { it.gpsAccuracyMetres }
                .takeIf { it.isNotEmpty() }
                ?.average()?.toFloat(),
            referenceCount = result.model.sortedVerifiedReferences.size,
            referenceSummaries = result.model.sortedVerifiedReferences.map {
                "${it.label}: ${it.existingChainage.format()} → ${it.actualChainage.format()} (${it.formattedOffset})"
            },
            exportFormats = emptyList(),
            exportedFilePaths = emptyMap(),
            validationStatus = if (result.chainageProgressionValid) "Verified" else "Review",
            createdAtMs = System.currentTimeMillis()
        )
        historyRecords = historyRepo.saveRecord(rec)
        activeHistoryRecordId = recordId
        return recordId
    }

    // Helper: write validated export bytes to SAF destination URI + verified local copy
    fun writeValidatedExportToUri(uri: Uri, req: PendingSaveRequest) {
        val pkg = importedPackage ?: return
        isProcessing = true
        processingStage = "Validating ${req.suggestedFileName}"
        processingPercent = 30
        errorMessage = null
        savedBannerArtifact = null
        lastRetryAction = { writeValidatedExportToUri(uri, req) }

        scope.launch {
            try {
                val artifactResult = withContext(Dispatchers.IO) {
                    val bytes = GlobalKmlKmzExporter.generateExportBytes(
                        pkg = pkg,
                        converted = req.result,
                        format = req.format,
                        singleCentrelineOnly = true
                    )
                    processingPercent = 62
                    processingStage = "Verifying KML / KMZ integrity"
                    val report = GlobalKmlKmzExporter.validateExportBytes(
                        bytes = bytes,
                        fileName = req.suggestedFileName,
                        format = req.format,
                        converted = req.result
                    )
                    if (!report.isValid) {
                        return@withContext Result.failure<ExportedAlignmentArtifact>(
                            IllegalStateException("Validation failed: ${report.summary}")
                        )
                    }
                    processingPercent = 82
                    processingStage = "Saving to selected folder"
                    context.contentResolver.openOutputStream(uri, "wt")?.use { out ->
                        out.write(bytes)
                        out.flush()
                    } ?: return@withContext Result.failure<ExportedAlignmentArtifact>(
                        IllegalStateException("Could not write to selected storage location.")
                    )

                    // Also keep a verified copy in converter history folder for quick share/re-open
                    val localCopy = File(historyRepo.exportsDirectory, req.suggestedFileName)
                    localCopy.writeBytes(bytes)
                    if (!localCopy.exists() || localCopy.length() == 0L) {
                        return@withContext Result.failure<ExportedAlignmentArtifact>(
                            IllegalStateException("Saved file verification failed.")
                        )
                    }

                    Result.success(
                        ExportedAlignmentArtifact(
                            format = req.format,
                            fileName = resolveDisplayName(context, uri) ?: req.suggestedFileName,
                            filePath = localCopy.absolutePath,
                            fileSizeBytes = bytes.size.toLong(),
                            exportedAtMs = System.currentTimeMillis(),
                            ctecsParserValidated = report.isValid,
                            validationSummary = report.summary,
                            validationReport = report,
                            savedLocationDisplay = resolveStorageLocationDisplay(uri),
                            savedContentUri = uri.toString()
                        )
                    )
                }

                artifactResult.onSuccess { artifact ->
                    processingPercent = 100
                    processingStage = "Saved"
                    val modeLabel = if (req.isDirectSingleCentreline) "Single Centreline" else req.result.model.modelType.label
                    val offsetLabel = if (req.isDirectSingleCentreline) "0 m" else formatSignedMetres(req.result.model.constantOffsetMetres ?: 0L)
                    val recordId = ensureHistorySaved(req.result, modeLabel, offsetLabel)
                    historyRecords = historyRepo.recordExportArtifact(recordId, artifact)
                    savedBannerArtifact = artifact
                }.onFailure { err ->
                    errorMessage = err.message ?: "Failed to save file."
                }
            } catch (e: Exception) {
                errorMessage = e.message ?: "Failed to save file."
            } finally {
                isProcessing = false
            }
        }
    }

    // Android SAF Pickers
    val openFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runImportFromUri(uri)
        }
    }

    val createDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { uri ->
        val req = pendingSaveRequest
        pendingSaveRequest = null
        if (uri != null && req != null) {
            writeValidatedExportToUri(uri, req)
        }
    }

    fun startSaveFlow(
        format: GlobalExportFormat,
        result: ConvertedAlignmentResult,
        isDirectSingleCentreline: Boolean
    ) {
        val suggested = if (isDirectSingleCentreline) {
            GlobalKmlKmzExporter.buildSingleCentrelineFileName(result.baseOutputName, format)
        } else {
            GlobalKmlKmzExporter.buildExportFileName(result.baseOutputName, format)
        }
        pendingSaveRequest = PendingSaveRequest(
            format = format,
            result = result,
            suggestedFileName = suggested,
            isDirectSingleCentreline = isDirectSingleCentreline
        )
        createDocumentLauncher.launch(suggested)
    }

    fun applyChainageCorrection(allowReapply: Boolean) {
        val pkg = importedPackage ?: return
        val cl = centreline ?: return
        val model = activeCorrectionModel ?: return
        isProcessing = true
        processingStage = "Applying chainage correction"
        processingPercent = 45
        errorMessage = null
        savedBannerArtifact = null
        lastRetryAction = { applyChainageCorrection(allowReapply) }

        scope.launch {
            try {
                val res = withContext(Dispatchers.Default) {
                    GlobalChainageCorrectionEngine.applyGlobalCorrection(
                        pkg = pkg,
                        centreline = cl,
                        model = model.copy(isApprovedByUser = true),
                        allowReapplyOnPreviouslyCorrectedFile = allowReapply,
                        chainageConfig = ChainageGenerationConfig(
                            intervalPreset = ChainageIntervalPreset.PRESERVE_EXISTING,
                            direction = cl.direction,
                            cleanSingleCentrelineOnly = true
                        )
                    )
                }
                res.onSuccess { converted ->
                    processingPercent = 100
                    processingStage = "Complete"
                    appliedCorrectionResult = converted
                    activeHistoryRecordId = null
                    val methodLabel = if (correctionMethod == ChainageCorrectionMethod.MANUAL_GLOBAL) {
                        "Manual Correction"
                    } else {
                        "Live GPS Correction"
                    }
                    val offsetLabel = converted.model.constantOffsetMetres?.let { formatSignedMetres(it) }
                        ?: "${formatSignedMetres(converted.model.minOffsetMetres)} to ${formatSignedMetres(converted.model.maxOffsetMetres)}"
                    ensureHistorySaved(converted, methodLabel, offsetLabel)
                }.onFailure { err ->
                    errorMessage = err.message ?: "Could not apply chainage correction."
                }
            } catch (e: Exception) {
                errorMessage = e.message ?: "Could not apply chainage correction."
            } finally {
                isProcessing = false
            }
        }
    }

    fun shareFilePath(path: String, fileName: String) {
        runCatching {
            val file = File(path)
            if (!file.exists()) {
                errorMessage = "Exported file is no longer available on device."
                return
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val mime = if (fileName.endsWith(".kml", ignoreCase = true)) {
                "application/vnd.google-earth.kml+xml"
            } else {
                "application/vnd.google-earth.kmz"
            }
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, fileName)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(shareIntent, "Share $fileName"))
        }.onFailure {
            errorMessage = "Unable to share file: ${it.message}"
        }
    }

    // Apply confirmation dialog
    if (showApplyConfirmDialog) {
        val pkg = importedPackage
        val model = activeCorrectionModel
        val bounds = activeRangeBounds
        val offsetSummary = model?.constantOffsetMetres?.let { formatSignedMetres(it) }
            ?: model?.let { "${formatSignedMetres(it.minOffsetMetres)} to ${formatSignedMetres(it.maxOffsetMetres)}" }
            ?: "0 m"
        val rangeLengthText = bounds?.let { formatLengthKmReadable((it.second - it.first).coerceAtLeast(0.0)) } ?: "Full"
        val rangeLabelText = bounds?.third ?: "Full Alignment"

        AlertDialog(
            onDismissRequest = { showApplyConfirmDialog = false },
            containerColor = colors.surface,
            title = {
                Text(
                    text = "Apply Chainage Correction",
                    color = colors.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    MinimalKeyValueRow("Offset", offsetSummary, valueColor = colors.accent)
                    MinimalKeyValueRow("Range", rangeLabelText)
                    MinimalKeyValueRow("Calibration Length", rangeLengthText)
                    if (pkg?.alreadyGlobalCorrected == true) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Note: This file already has a previous correction applied. Confirm only if you intend to adjust it again.",
                            color = colors.warning,
                            fontSize = 11.sp,
                            lineHeight = 15.sp
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showApplyConfirmDialog = false
                        applyChainageCorrection(allowReapply = true)
                    },
                    modifier = Modifier.testTag("gcc_confirm_apply_button"),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.accent,
                        contentColor = colors.onAccent
                    )
                ) {
                    Text("Apply", fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            },
            dismissButton = {
                TextButton(onClick = { showApplyConfirmDialog = false }) {
                    Text("Cancel", color = colors.textSecondary, fontSize = 13.sp)
                }
            }
        )
    }

    // Main screen layout
    Column(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (colors.isPencilArt) Modifier.pencilDraftingSheetBackground(enabled = true, isDarkGraphite = colors.isDark)
                else Modifier.background(colors.background)
            )
            .statusBarsPadding()
            .testTag("global_chainage_correction_screen")
    ) {
        // Minimalist Header Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(38.dp)) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = colors.textPrimary,
                    modifier = Modifier.size(20.dp)
                )
            }
            Text(
                text = "KMZ / KML Converter",
                color = colors.textPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 4.dp)
            )
            IconButton(
                onClick = { activeTab = if (activeTab == 0) 1 else 0 },
                modifier = Modifier
                    .size(38.dp)
                    .testTag("gcc_history_toggle_button")
            ) {
                Icon(
                    imageVector = if (activeTab == 0) Icons.Outlined.History else Icons.Outlined.Route,
                    contentDescription = if (activeTab == 0) "History" else "Converter",
                    tint = if (activeTab == 1) colors.accent else colors.textSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
        if (colors.isPencilArt) {
            PencilScaleRuler(
                orientation = PencilRulerOrientation.HORIZONTAL,
                tickStep = 10.dp,
                showLabels = false,
                style = PencilStrokeStyle.FINE_GRAPHITE,
                modifier = Modifier.padding(horizontal = 8.dp)
            )
        } else {
            HorizontalDivider(color = colors.subtleSeparator, thickness = 0.5.dp)
        }

        // Smooth transition between Converter and History
        AnimatedContent(
            targetState = activeTab,
            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
            label = "converter_tab_content",
            modifier = Modifier.weight(1f)
        ) { tab ->
            if (tab == 1) {
                MinimalHistoryList(
                    records = historyRecords,
                    onShare = { path, name -> shareFilePath(path, name) },
                    onDelete = { id -> historyRecords = historyRepo.deleteRecord(id) }
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("gcc_converter_list"),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // 1. Upload KMZ/KML Row
                    item(key = "upload_section") {
                        UploadFileSection(
                            pkg = importedPackage,
                            isProcessing = isProcessing,
                            onSelectFile = {
                                openFileLauncher.launch(
                                    arrayOf(
                                        "application/vnd.google-earth.kmz",
                                        "application/vnd.google-earth.kml+xml",
                                        "application/zip",
                                        "application/octet-stream",
                                        "text/xml",
                                        "application/xml",
                                        "*/*"
                                    )
                                )
                            },
                            onRemoveFile = { resetSessionForNewFile(null, null) }
                        )
                    }

                    // Animated Processing Progress (actual % + current stage + Cancel)
                    item(key = "progress_banner") {
                        AnimatedVisibility(
                            visible = isProcessing,
                            enter = fadeIn(tween(160)) + expandVertically(),
                            exit = fadeOut(tween(140)) + shrinkVertically()
                        ) {
                            ProcessingProgressCard(
                                stage = processingStage.ifBlank { "Processing…" },
                                percent = processingPercent,
                                animatedProgress = animatedProgress,
                                onCancel = { cancelActiveProcessing() }
                            )
                        }
                    }

                    // Error Banner with Retry
                    item(key = "error_banner") {
                        AnimatedVisibility(
                            visible = errorMessage != null,
                            enter = fadeIn(tween(160)) + expandVertically(),
                            exit = fadeOut(tween(140)) + shrinkVertically()
                        ) {
                            ErrorRetryBanner(
                                message = errorMessage.orEmpty(),
                                canRetry = lastRetryAction != null,
                                onRetry = {
                                    errorMessage = null
                                    lastRetryAction?.invoke()
                                },
                                onDismiss = { errorMessage = null }
                            )
                        }
                    }

                    // Animated Save Success Banner
                    item(key = "success_banner") {
                        AnimatedVisibility(
                            visible = savedBannerArtifact != null,
                            enter = fadeIn(tween(200)) + expandVertically(),
                            exit = fadeOut(tween(160)) + shrinkVertically()
                        ) {
                            savedBannerArtifact?.let { artifact ->
                                SaveSuccessBanner(
                                    artifact = artifact,
                                    activeProject = activeProject,
                                    projectImportStatus = projectImportStatus,
                                    onShare = { shareFilePath(artifact.filePath, artifact.fileName) },
                                    onImportToProject = if (activeProject != null && onImportIntoActiveProject != null) {
                                        {
                                            val f = File(artifact.filePath)
                                            onImportIntoActiveProject(f, artifact.fileName) { _, msg ->
                                                projectImportStatus = msg
                                            }
                                        }
                                    } else {
                                        null
                                    }
                                )
                            }
                        }
                    }

                    // Duplicate-correction warning if source file was already corrected
                    if (importedPackage?.alreadyGlobalCorrected == true) {
                        item(key = "already_corrected_notice") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(colors.warning.copy(alpha = 0.10f))
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.ErrorOutline,
                                    contentDescription = null,
                                    tint = colors.warning,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "File already has corrected chainages",
                                    color = colors.warning,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }

                    // Primary Options: Convert | Chainage Correction (shown once file is selected)
                    val pkg = importedPackage
                    val cl = centreline
                    if (pkg != null && cl != null && cl.points.size >= 2) {
                        item(key = "primary_options") {
                            PrimaryModeSelector(
                                selected = primaryMode,
                                onSelect = { mode ->
                                    primaryMode = mode
                                    savedBannerArtifact = null
                                    errorMessage = null
                                }
                            )
                        }

                        if (primaryMode == ConverterPrimaryMode.DIRECT_EXPORT) {
                            item(key = "convert_preview") {
                                ConvertPreviewCard(
                                    centreline = cl,
                                    previewResult = convertPreviewResult,
                                    intervalPreset = intervalPreset,
                                    onSelectInterval = { intervalPreset = it },
                                    onFlipDirection = {
                                        centreline = CentrelineGenerator.approveCentreline(
                                            CentrelineGenerator.reverseCentrelineDirection(cl)
                                        )
                                        savedBannerArtifact = null
                                    }
                                )
                            }
                            item(key = "convert_save") {
                                SaveFormatButtonsRow(
                                    enabled = convertPreviewResult != null,
                                    onSaveFormat = { fmt ->
                                        val res = convertPreviewResult
                                        if (res != null) {
                                            startSaveFlow(
                                                format = fmt,
                                                result = res,
                                                isDirectSingleCentreline = true
                                            )
                                        }
                                    }
                                )
                            }
                        } else {
                            val applied = appliedCorrectionResult
                            if (applied != null) {
                                item(key = "applied_summary") {
                                    AppliedSummaryCard(
                                        result = applied,
                                        onUndo = {
                                            appliedCorrectionResult = null
                                            savedBannerArtifact = null
                                        }
                                    )
                                }
                                item(key = "applied_save") {
                                    SaveFormatButtonsRow(
                                        enabled = true,
                                        onSaveFormat = { fmt ->
                                            startSaveFlow(
                                                format = fmt,
                                                result = applied,
                                                isDirectSingleCentreline = false
                                            )
                                        }
                                    )
                                }
                            } else {
                                item(key = "correction_method_toggle") {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        CompactMethodChip(
                                            label = "Live Location",
                                            icon = Icons.Outlined.MyLocation,
                                            selected = correctionMethod == ChainageCorrectionMethod.LOCATION_BASED,
                                            onClick = {
                                                correctionMethod = ChainageCorrectionMethod.LOCATION_BASED
                                                errorMessage = null
                                            },
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("gcc_method_location")
                                        )
                                        CompactMethodChip(
                                            label = "Manual",
                                            icon = Icons.Outlined.Edit,
                                            selected = correctionMethod == ChainageCorrectionMethod.MANUAL_GLOBAL,
                                            onClick = {
                                                correctionMethod = ChainageCorrectionMethod.MANUAL_GLOBAL
                                                errorMessage = null
                                            },
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("gcc_method_manual")
                                        )
                                    }
                                }

                                item(key = "correction_inputs") {
                                    AnimatedContent(
                                        targetState = correctionMethod,
                                        transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(120)) },
                                        label = "correction_method_inputs"
                                    ) { currentMethod ->
                                        when (currentMethod) {
                                            ChainageCorrectionMethod.LOCATION_BASED -> {
                                                LiveLocationInputsCard(
                                                    locationState = locationState,
                                                    liveMatch = liveMatch,
                                                    liveActualInput = liveActualInput,
                                                    onLiveActualInputChange = { liveActualInput = it },
                                                    pendingOffsetMetres = livePendingOffsetMetres,
                                                    references = liveReferences,
                                                    onCaptureGpsMatch = {
                                                        val pt = locationState.point
                                                        if (pt == null) {
                                                            errorMessage = "Waiting for GPS fix. Move to open sky and retry."
                                                        } else {
                                                            errorMessage = null
                                                            liveMatch = GlobalChainageCorrectionEngine.matchCoordinateToAlignment(pkg, cl, pt)
                                                        }
                                                    },
                                                    onAddReference = {
                                                        val match = liveMatch
                                                        val actual = liveActualParsed
                                                        if (match == null) {
                                                            errorMessage = "Match current GPS location first."
                                                        } else if (actual == null) {
                                                            errorMessage = "Enter a valid actual chainage (e.g. 208+650)."
                                                        } else {
                                                            val ref = GlobalChainageCorrectionEngine.createReferencePoint(
                                                                pkg = pkg,
                                                                centreline = cl,
                                                                latitude = match.inputPoint.latitude,
                                                                longitude = match.inputPoint.longitude,
                                                                gpsAccuracyMetres = locationState.accuracy,
                                                                locationSource = ReferenceLocationSource.LIVE_GPS,
                                                                actualSiteChainageMetres = actual,
                                                                label = "Pt ${liveReferences.size + 1}"
                                                            )
                                                            liveReferences = liveReferences + ref
                                                            liveActualInput = ""
                                                            errorMessage = null
                                                        }
                                                    },
                                                    onRemoveReference = { id ->
                                                        liveReferences = liveReferences.filterNot { it.id == id }
                                                    }
                                                )
                                            }

                                            ChainageCorrectionMethod.MANUAL_GLOBAL -> {
                                                ManualInputsCard(
                                                    originalInput = manualOriginalInput,
                                                    onOriginalChange = { manualOriginalInput = it },
                                                    correctedInput = manualCorrectedInput,
                                                    onCorrectedChange = { manualCorrectedInput = it },
                                                    calculatedOffsetMetres = manualOffsetMetres
                                                )
                                            }
                                        }
                                    }
                                }

                                item(key = "correction_range") {
                                    RangeSelectionCard(
                                        selectedPreset = selectedRangePreset,
                                        onSelectPreset = { selectedRangePreset = it },
                                        customStartInput = customRangeStartInput,
                                        onCustomStartChange = { customRangeStartInput = it },
                                        customEndInput = customRangeEndInput,
                                        onCustomEndChange = { customRangeEndInput = it },
                                        pkg = pkg,
                                        centreline = cl,
                                        activeRangeBounds = activeRangeBounds
                                    )
                                }

                                if (activeCorrectionModel != null && previewStations.isNotEmpty()) {
                                    item(key = "correction_preview") {
                                        CalibrationPreviewCard(
                                            activeModel = activeCorrectionModel,
                                            activeRangeBounds = activeRangeBounds,
                                            previewStations = previewStations
                                        )
                                    }
                                }

                                item(key = "correction_apply") {
                                    Button(
                                        onClick = {
                                            if (activeCorrectionModel == null) {
                                                errorMessage = if (correctionMethod == ChainageCorrectionMethod.MANUAL_GLOBAL) {
                                                    "Enter both Original and Corrected chainages."
                                                } else {
                                                    "Match GPS location and enter Actual Site Chainage."
                                                }
                                            } else {
                                                errorMessage = null
                                                showApplyConfirmDialog = true
                                            }
                                        },
                                        enabled = activeCorrectionModel != null,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(44.dp)
                                            .testTag(
                                                if (correctionMethod == ChainageCorrectionMethod.MANUAL_GLOBAL) {
                                                    "gcc_manual_apply_button"
                                                } else {
                                                    "gcc_apply_correction_button"
                                                }
                                            ),
                                        shape = RoundedCornerShape(10.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = colors.accent,
                                            contentColor = colors.onAccent,
                                            disabledContainerColor = colors.subtleSeparator,
                                            disabledContentColor = colors.textMuted
                                        )
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.CheckCircle,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "Apply Correction",
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                        }
                    }

                    item(key = "bottom_space") {
                        Spacer(modifier = Modifier.height(24.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun UploadFileSection(
    pkg: ImportedAlignmentPackage?,
    isProcessing: Boolean,
    onSelectFile: () -> Unit,
    onRemoveFile: () -> Unit
) {
    val colors = CtecsTheme.colors

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, colors.subtleSeparator, RoundedCornerShape(12.dp))
            .clickable(enabled = !isProcessing, onClick = onSelectFile)
            .testTag("gcc_import_button"),
        color = colors.surface,
        shape = RoundedCornerShape(12.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(colors.accent.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (pkg == null) Icons.Outlined.FileUpload else Icons.Outlined.Description,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(18.dp)
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = pkg?.fileName ?: "Upload KMZ / KML",
                    color = colors.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (pkg == null) {
                        "Select file from device storage"
                    } else {
                        "${formatFileSizeReadable(pkg.fileSizeBytes)} • Tap to change"
                    },
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (pkg != null) {
                IconButton(
                    onClick = onRemoveFile,
                    modifier = Modifier
                        .size(32.dp)
                        .testTag("gcc_remove_file_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Close,
                        contentDescription = "Remove file",
                        tint = colors.textSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ProcessingProgressCard(
    stage: String,
    percent: Int,
    animatedProgress: Float,
    onCancel: () -> Unit
) {
    val colors = CtecsTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surface)
            .border(1.dp, colors.subtleSeparator, RoundedCornerShape(12.dp))
            .padding(12.dp)
            .testTag("gcc_processing_card"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(15.dp),
                strokeWidth = 2.dp,
                color = colors.accent
            )
            Text(
                text = stage,
                color = colors.textPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "${percent.coerceIn(0, 100)}%",
                color = colors.accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace
            )
            Text(
                text = "Cancel",
                color = colors.textSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onCancel)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
                    .testTag("gcc_cancel_processing_button")
            )
        }
        LinearProgressIndicator(
            progress = { animatedProgress },
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp)),
            color = colors.accent,
            trackColor = colors.subtleSeparator,
            strokeCap = StrokeCap.Round
        )
    }
}

@Composable
private fun ErrorRetryBanner(
    message: String,
    canRetry: Boolean,
    onRetry: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = CtecsTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colors.error.copy(alpha = 0.10f))
            .border(1.dp, colors.error.copy(alpha = 0.30f), RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 9.dp)
            .testTag("gcc_error_banner"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = Icons.Outlined.ErrorOutline,
            contentDescription = null,
            tint = colors.error,
            modifier = Modifier.size(16.dp)
        )
        Text(
            text = message,
            color = colors.textPrimary,
            fontSize = 12.sp,
            modifier = Modifier.weight(1f)
        )
        if (canRetry) {
            Text(
                text = "Retry",
                color = colors.accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onRetry)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
                    .testTag("gcc_retry_button")
            )
        }
        IconButton(onClick = onDismiss, modifier = Modifier.size(24.dp)) {
            Icon(
                imageVector = Icons.Outlined.Close,
                contentDescription = "Dismiss",
                tint = colors.textSecondary,
                modifier = Modifier.size(14.dp)
            )
        }
    }
}

@Composable
private fun SaveSuccessBanner(
    artifact: ExportedAlignmentArtifact,
    activeProject: ManagedProject?,
    projectImportStatus: String?,
    onShare: () -> Unit,
    onImportToProject: (() -> Unit)?
) {
    val colors = CtecsTheme.colors
    var appeared by remember(artifact.exportedAtMs) { mutableStateOf(false) }
    LaunchedEffect(artifact.exportedAtMs) { appeared = true }
    val iconScale by animateFloatAsState(
        targetValue = if (appeared) 1f else 0.4f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "save_success_scale"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.success.copy(alpha = 0.10f))
            .border(1.dp, colors.success.copy(alpha = 0.30f), RoundedCornerShape(12.dp))
            .padding(12.dp)
            .testTag("gcc_save_success_banner"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.CheckCircle,
                contentDescription = "Saved",
                tint = colors.success,
                modifier = Modifier
                    .size(20.dp)
                    .scale(iconScale)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Saved • ${artifact.fileName}",
                    color = colors.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${artifact.savedLocationDisplay ?: "Device Storage"} • ${formatFileSizeReadable(artifact.fileSizeBytes)} • Verified",
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(
                onClick = onShare,
                modifier = Modifier
                    .size(32.dp)
                    .testTag("gcc_share_saved_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Share,
                    contentDescription = "Share",
                    tint = colors.accent,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
        if (onImportToProject != null && activeProject != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = projectImportStatus ?: "Load into ${activeProject.name}",
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "Use in Project",
                    color = colors.accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(onClick = onImportToProject)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
private fun PrimaryModeSelector(
    selected: ConverterPrimaryMode,
    onSelect: (ConverterPrimaryMode) -> Unit
) {
    val colors = CtecsTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surface)
            .border(1.dp, colors.subtleSeparator, RoundedCornerShape(12.dp))
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        ModePillButton(
            label = "Convert",
            icon = Icons.Outlined.Route,
            selected = selected == ConverterPrimaryMode.DIRECT_EXPORT,
            onClick = { onSelect(ConverterPrimaryMode.DIRECT_EXPORT) },
            modifier = Modifier
                .weight(1f)
                .testTag("gcc_mode_direct")
        )
        ModePillButton(
            label = "Chainage Correction",
            icon = Icons.Outlined.Tune,
            selected = selected == ConverterPrimaryMode.CHAINAGE_CORRECTION,
            onClick = { onSelect(ConverterPrimaryMode.CHAINAGE_CORRECTION) },
            modifier = Modifier
                .weight(1f)
                .testTag("gcc_mode_correction")
        )
    }
}

@Composable
private fun ModePillButton(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = CtecsTheme.colors
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) colors.accent else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) colors.onAccent else colors.textSecondary,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            color = if (selected) colors.onAccent else colors.textSecondary,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ConvertPreviewCard(
    centreline: CentrelineResult,
    previewResult: ConvertedAlignmentResult?,
    intervalPreset: ChainageIntervalPreset,
    onSelectInterval: (ChainageIntervalPreset) -> Unit,
    onFlipDirection: () -> Unit
) {
    val colors = CtecsTheme.colors

    // Simple Preview
    Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(colors.surface)
                .border(1.dp, colors.subtleSeparator, RoundedCornerShape(12.dp))
                .padding(14.dp)
                .testTag("gcc_convert_preview"),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Centreline Preview",
                    color = colors.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onFlipDirection)
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.SwapVert,
                        contentDescription = "Flip direction",
                        tint = colors.accent,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = if (centreline.direction == AlignmentDirection.DECREASING) "Decreasing" else "Increasing",
                        color = colors.accent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            HorizontalDivider(color = colors.subtleSeparator, thickness = 0.5.dp)

            MinimalKeyValueRow(
                label = "Start Chainage",
                value = previewResult?.correctedStartChainage?.format() ?: "0+000"
            )
            MinimalKeyValueRow(
                label = "End Chainage",
                value = previewResult?.correctedEndChainage?.format() ?: formatLengthKmReadable(centreline.totalLengthMetres)
            )
            MinimalKeyValueRow(
                label = "Length",
                value = formatLengthKmReadable(centreline.totalLengthMetres)
            )
            MinimalKeyValueRow(
                label = "Stations",
                value = "${previewResult?.correctedPlacemarks?.size ?: 0} markers"
            )

            // Compact station interval selector
            HorizontalDivider(color = colors.subtleSeparator, thickness = 0.5.dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Interval",
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(end = 2.dp)
                )
                listOf(
                    ChainageIntervalPreset.PRESERVE_EXISTING to "Auto",
                    ChainageIntervalPreset.INTERVAL_100M to "100 m",
                    ChainageIntervalPreset.INTERVAL_250M to "250 m",
                    ChainageIntervalPreset.INTERVAL_500M to "500 m",
                    ChainageIntervalPreset.INTERVAL_1000M to "1 km"
                ).forEach { (preset, label) ->
                    CompactChip(
                        label = label,
                        selected = intervalPreset == preset,
                        onClick = { onSelectInterval(preset) }
                    )
                }
            }
        }
}

@Composable
private fun LiveLocationInputsCard(
    locationState: LocationState,
    liveMatch: GlobalChainageCorrectionEngine.CoordinateMatchResult?,
    liveActualInput: String,
    onLiveActualInputChange: (String) -> Unit,
    pendingOffsetMetres: Long?,
    references: List<CorrectionReferencePoint>,
    onCaptureGpsMatch: () -> Unit,
    onAddReference: () -> Unit,
    onRemoveReference: (String) -> Unit
) {
    val colors = CtecsTheme.colors
    val hasGps = locationState.point != null

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surface)
            .border(1.dp, colors.subtleSeparator, RoundedCornerShape(12.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // GPS Match Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(if (hasGps) colors.success else colors.warning)
                )
                Text(
                    text = if (hasGps) {
                        val acc = locationState.accuracy?.let { "±${it.roundToLong()} m" } ?: "GPS Ready"
                        val lane = liveMatch?.matchedCarriageway?.label ?: "Centreline"
                        "$lane • $acc"
                    } else {
                        "GPS not locked"
                    },
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(colors.accent.copy(alpha = 0.12f))
                    .clickable(onClick = onCaptureGpsMatch)
                    .padding(horizontal = 10.dp, vertical = 5.dp)
                    .testTag("gcc_get_gps_button"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.MyLocation,
                    contentDescription = "Match GPS",
                    tint = colors.accent,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = if (liveMatch == null) "Match GPS" else "Refresh",
                    color = colors.accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        // Automatically matched Original KMZ Chainage
        MinimalKeyValueRow(
            label = "Original KMZ Chainage",
            value = liveMatch?.let { Chainage(it.existingFileChainageMetres).format() } ?: "—",
            valueColor = colors.textPrimary
        )

        // Actual Site Chainage Input
        CompactChainageTextField(
            label = "Actual Site Chainage",
            placeholder = "e.g. 208+650",
            value = liveActualInput,
            onValueChange = onLiveActualInputChange,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("gcc_actual_chainage_input")
        )

        // Instant Auto-Calculated Offset Row + Optional Add Reference Point
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "Correction:",
                    color = colors.textSecondary,
                    fontSize = 12.sp
                )
                Text(
                    text = pendingOffsetMetres?.let { formatSignedMetres(it) }
                        ?: references.lastOrNull()?.formattedOffset
                        ?: "—",
                    color = colors.accent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.testTag("gcc_live_offset_value")
                )
            }
            if (liveMatch != null && pendingOffsetMetres != null) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .border(1.dp, colors.subtleSeparator, RoundedCornerShape(8.dp))
                        .clickable(onClick = onAddReference)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .testTag("gcc_add_reference_button"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = "Add point",
                        tint = colors.textPrimary,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = "Add Point",
                        color = colors.textPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }

        // Captured Multi-Reference Points (if user adds more than one)
        if (references.isNotEmpty()) {
            HorizontalDivider(color = colors.subtleSeparator, thickness = 0.5.dp)
            Column(
                modifier = Modifier.testTag("gcc_reference_comparison_table"),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                references.forEach { ref ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "${ref.label}  ${ref.existingChainage.format()} → ${ref.actualChainage.format()}",
                            color = colors.textPrimary,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = ref.formattedOffset,
                            color = colors.accent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace
                        )
                        IconButton(
                            onClick = { onRemoveReference(ref.id) },
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "Remove point",
                                tint = colors.textMuted,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ManualInputsCard(
    originalInput: String,
    onOriginalChange: (String) -> Unit,
    correctedInput: String,
    onCorrectedChange: (String) -> Unit,
    calculatedOffsetMetres: Long?
) {
    val colors = CtecsTheme.colors

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surface)
            .border(1.dp, colors.subtleSeparator, RoundedCornerShape(12.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Only TWO inputs as requested
        CompactChainageTextField(
            label = "Original KMZ Chainage",
            placeholder = "e.g. 208+427",
            value = originalInput,
            onValueChange = onOriginalChange,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("gcc_manual_existing_input")
        )
        CompactChainageTextField(
            label = "Corrected / Actual Chainage",
            placeholder = "e.g. 208+650",
            value = correctedInput,
            onValueChange = onCorrectedChange,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("gcc_manual_actual_input")
        )

        // Instant Auto-Calculated Offset
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(colors.secondarySurface)
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Correction",
                color = colors.textSecondary,
                fontSize = 12.sp
            )
            Text(
                text = calculatedOffsetMetres?.let { formatSignedMetres(it) } ?: "—",
                color = if (calculatedOffsetMetres != null) colors.accent else colors.textMuted,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.testTag("gcc_manual_offset_value")
            )
        }
    }
}

@Composable
private fun RangeSelectionCard(
    selectedPreset: ValidationRangePreset,
    onSelectPreset: (ValidationRangePreset) -> Unit,
    customStartInput: String,
    onCustomStartChange: (String) -> Unit,
    customEndInput: String,
    onCustomEndChange: (String) -> Unit,
    pkg: ImportedAlignmentPackage,
    centreline: CentrelineResult,
    activeRangeBounds: Triple<Double, Double, String>?
) {
    val colors = CtecsTheme.colors
    val calibrationLength = activeRangeBounds?.let { (it.second - it.first).coerceAtLeast(0.0) }
        ?: centreline.totalLengthMetres
    val rangeStartCh = activeRangeBounds?.let {
        Chainage(GlobalChainageCorrectionEngine.existingChainageAtDistance(pkg, centreline, it.first)).format()
    }
    val rangeEndCh = activeRangeBounds?.let {
        Chainage(GlobalChainageCorrectionEngine.existingChainageAtDistance(pkg, centreline, it.second)).format()
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surface)
            .border(1.dp, colors.subtleSeparator, RoundedCornerShape(12.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Calibration Range",
                color = colors.textPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = formatLengthKmReadable(calibrationLength),
                color = colors.accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.testTag("gcc_calibration_length_value")
            )
        }

        // Exact 6 range options
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(
                Triple(ValidationRangePreset.RANGE_2_KM, "2 KM", "gcc_range_2km"),
                Triple(ValidationRangePreset.RANGE_3_KM, "3 KM", "gcc_range_3km"),
                Triple(ValidationRangePreset.RANGE_5_KM, "5 KM", "gcc_range_5km"),
                Triple(ValidationRangePreset.RANGE_10_KM, "10 KM", "gcc_range_10km"),
                Triple(ValidationRangePreset.CUSTOM, "Custom Range", "gcc_range_custom"),
                Triple(ValidationRangePreset.ENTIRE_ALIGNMENT, "Full Alignment", "gcc_range_full")
            ).forEach { (preset, label, tag) ->
                CompactChip(
                    label = label,
                    selected = selectedPreset == preset,
                    onClick = { onSelectPreset(preset) },
                    modifier = Modifier.testTag(tag)
                )
            }
        }

        // Custom Range Start/End inputs
        AnimatedVisibility(
            visible = selectedPreset == ValidationRangePreset.CUSTOM,
            enter = fadeIn(tween(160)) + expandVertically(),
            exit = fadeOut(tween(120)) + shrinkVertically()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CompactChainageTextField(
                    label = "From",
                    placeholder = "205+000",
                    value = customStartInput,
                    onValueChange = onCustomStartChange,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("gcc_custom_range_start_input")
                )
                CompactChainageTextField(
                    label = "To",
                    placeholder = "210+000",
                    value = customEndInput,
                    onValueChange = onCustomEndChange,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("gcc_custom_range_end_input")
                )
            }
        }

        if (rangeStartCh != null && rangeEndCh != null) {
            Text(
                text = "$rangeStartCh → $rangeEndCh",
                color = colors.textSecondary,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

@Composable
private fun CalibrationPreviewCard(
    activeModel: GlobalCorrectionModel?,
    activeRangeBounds: Triple<Double, Double, String>?,
    previewStations: List<AlignmentPreviewStation>
) {
    val colors = CtecsTheme.colors
    val offsetLabel = activeModel?.constantOffsetMetres?.let { formatSignedMetres(it) }
        ?: activeModel?.let { "${formatSignedMetres(it.minOffsetMetres)} to ${formatSignedMetres(it.maxOffsetMetres)}" }
        ?: "0 m"
    val calLength = activeRangeBounds?.let { formatLengthKmReadable((it.second - it.first).coerceAtLeast(0.0)) } ?: "—"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surface)
            .border(1.dp, colors.subtleSeparator, RoundedCornerShape(12.dp))
            .padding(14.dp)
            .testTag("gcc_preview_station_table"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Preview",
                color = colors.textPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "$offsetLabel • $calLength",
                color = colors.accent,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace
            )
        }
        HorizontalDivider(color = colors.subtleSeparator, thickness = 0.5.dp)

        // Compact header row
        Row(modifier = Modifier.fillMaxWidth()) {
            Text("Original", color = colors.textMuted, fontSize = 10.sp, modifier = Modifier.weight(1f))
            Text("Corrected", color = colors.textMuted, fontSize = 10.sp, modifier = Modifier.weight(1f))
            Text("Offset", color = colors.textMuted, fontSize = 10.sp)
        }

        previewStations.take(6).forEach { st ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = st.existingChainage.format(),
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = st.correctedChainage.format(),
                    color = if (st.isWithinAppliedRange) colors.textPrimary else colors.textMuted,
                    fontSize = 12.sp,
                    fontWeight = if (st.isWithinAppliedRange) FontWeight.SemiBold else FontWeight.Normal,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = if (st.isWithinAppliedRange) formatSignedMetres(st.offsetMetres) else "0 m",
                    color = if (st.isWithinAppliedRange) colors.accent else colors.textMuted,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace
                )
            }
        }
    }
}

@Composable
private fun AppliedSummaryCard(
    result: ConvertedAlignmentResult,
    onUndo: () -> Unit
) {
    val colors = CtecsTheme.colors
    val offsetText = result.model.constantOffsetMetres?.let { formatSignedMetres(it) }
        ?: "${formatSignedMetres(result.model.minOffsetMetres)} to ${formatSignedMetres(result.model.maxOffsetMetres)}"
    val lengthText = result.model.appliedRangeLengthMetres?.let { formatLengthKmReadable(it) }
        ?: formatLengthKmReadable(result.centreline.totalLengthMetres)

    Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(colors.surface)
                .border(1.dp, colors.success.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                .padding(14.dp)
                .testTag("gcc_applied_summary_card"),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.CheckCircle,
                        contentDescription = null,
                        tint = colors.success,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Correction Ready",
                        color = colors.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onUndo)
                        .padding(horizontal = 6.dp, vertical = 3.dp)
                        .testTag("gcc_undo_correction_button"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Outlined.Undo,
                        contentDescription = "Undo",
                        tint = colors.textSecondary,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "Edit",
                        color = colors.textSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            HorizontalDivider(color = colors.subtleSeparator, thickness = 0.5.dp)

            MinimalKeyValueRow(
                label = "Original",
                value = "${result.originalStartChainage.format()} → ${result.originalEndChainage.format()}"
            )
            MinimalKeyValueRow(
                label = "Corrected",
                value = "${result.correctedStartChainage.format()} → ${result.correctedEndChainage.format()}",
                valueColor = colors.accent
            )
            MinimalKeyValueRow(
                label = "Offset",
                value = offsetText
            )
            MinimalKeyValueRow(
                label = "Range",
                value = "${result.model.appliedRangeLabel} ($lengthText)"
            )
        }
}

@Composable
private fun SaveFormatButtonsRow(
    enabled: Boolean,
    onSaveFormat: (GlobalExportFormat) -> Unit
) {
    val colors = CtecsTheme.colors

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surface)
            .border(1.dp, colors.subtleSeparator, RoundedCornerShape(12.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.FolderOpen,
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = "Save To Device",
                color = colors.textPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        // Primary CTECS-Compatible KMZ button
        Button(
            onClick = { onSaveFormat(GlobalExportFormat.CTECS_COMPATIBLE_KMZ) },
            enabled = enabled,
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
                .testTag("gcc_save_storage_ctecs_button"),
            shape = RoundedCornerShape(10.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = colors.accent,
                contentColor = colors.onAccent,
                disabledContainerColor = colors.subtleSeparator,
                disabledContentColor = colors.textMuted
            )
        ) {
            Icon(
                imageVector = Icons.Outlined.SaveAlt,
                contentDescription = null,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text("Save CTECS KMZ", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }

        // Secondary Save KMZ & Save KML buttons side-by-side
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = { onSaveFormat(GlobalExportFormat.STANDARD_KMZ) },
                enabled = enabled,
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
                    .testTag("gcc_save_storage_kmz_button"),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.SaveAlt,
                    contentDescription = null,
                    tint = colors.textPrimary,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text("Save KMZ", color = colors.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
            OutlinedButton(
                onClick = { onSaveFormat(GlobalExportFormat.STANDARD_KML) },
                enabled = enabled,
                modifier = Modifier
                    .weight(1f)
                    .height(40.dp)
                    .testTag("gcc_save_storage_kml_button"),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.SaveAlt,
                    contentDescription = null,
                    tint = colors.textPrimary,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text("Save KML", color = colors.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun CompactMethodChip(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = CtecsTheme.colors
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) colors.accent.copy(alpha = 0.14f) else colors.surface)
            .border(
                width = 1.dp,
                color = if (selected) colors.accent else colors.subtleSeparator,
                shape = RoundedCornerShape(10.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) colors.accent else colors.textSecondary,
            modifier = Modifier.size(15.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            color = if (selected) colors.accent else colors.textPrimary,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun CompactChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = CtecsTheme.colors
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) colors.accent else colors.secondarySurface)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) colors.onAccent else colors.textSecondary,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1
        )
    }
}

@Composable
private fun CompactChainageTextField(
    label: String,
    placeholder: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = CtecsTheme.colors
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        label = { Text(label, fontSize = 12.sp) },
        placeholder = { Text(placeholder, color = colors.textMuted, fontSize = 12.sp) },
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = colors.accent,
            unfocusedBorderColor = colors.subtleSeparator,
            focusedLabelColor = colors.accent,
            unfocusedLabelColor = colors.textSecondary,
            focusedTextColor = colors.textPrimary,
            unfocusedTextColor = colors.textPrimary,
            cursorColor = colors.accent
        )
    )
}

@Composable
private fun MinimalKeyValueRow(
    label: String,
    value: String,
    valueColor: Color = CtecsTheme.colors.textPrimary
) {
    val colors = CtecsTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            color = colors.textSecondary,
            fontSize = 12.sp
        )
        Text(
            text = value,
            color = valueColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = FontFamily.Monospace
        )
    }
}

@Composable
private fun MinimalHistoryList(
    records: List<ConversionHistoryRecord>,
    onShare: (String, String) -> Unit,
    onDelete: (String) -> Unit
) {
    val colors = CtecsTheme.colors
    val dateFmt = remember { SimpleDateFormat("dd MMM, HH:mm", Locale.US) }

    if (records.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.History,
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.size(28.dp)
                )
                Text(
                    text = "No conversion history",
                    color = colors.textSecondary,
                    fontSize = 13.sp
                )
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("gcc_history_list"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(records, key = { it.id }) { rec ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.surface)
                    .border(1.dp, colors.subtleSeparator, RoundedCornerShape(12.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = rec.originalFileName,
                            color = colors.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${dateFmt.format(Date(rec.createdAtMs))} • ${rec.modelTypeLabel}",
                            color = colors.textMuted,
                            fontSize = 11.sp
                        )
                    }
                    IconButton(
                        onClick = { onDelete(rec.id) },
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Delete,
                            contentDescription = "Delete",
                            tint = colors.textSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                MinimalKeyValueRow("Range", rec.correctedRangeLabel)
                MinimalKeyValueRow("Offset", "${rec.offsetSummary} (${rec.validationRangeLabel})", valueColor = colors.accent)
                if (rec.exportedFilePaths.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        rec.exportedFilePaths.forEach { (fmtLabel, path) ->
                            val shortName = when {
                                fmtLabel.contains("CTECS", true) -> "Share CTECS KMZ"
                                fmtLabel.contains("KML", true) -> "Share KML"
                                else -> "Share KMZ"
                            }
                            CompactChip(
                                label = shortName,
                                selected = false,
                                onClick = { onShare(path, File(path).name) }
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun resolveDisplayName(context: Context, uri: Uri): String? {
    return runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
}

private fun resolveStorageLocationDisplay(uri: Uri): String {
    val auth = uri.authority.orEmpty()
    val seg = Uri.decode(uri.lastPathSegment.orEmpty())
    return when {
        auth.contains("downloads", ignoreCase = true) -> "Downloads"
        seg.startsWith("primary:", ignoreCase = true) -> {
            val rel = seg.removePrefix("primary:").substringBeforeLast('/', "")
            if (rel.isBlank()) "Internal Storage" else "Internal Storage / $rel"
        }
        seg.contains(":") -> {
            val vol = seg.substringBefore(':')
            val rel = seg.substringAfter(':').substringBeforeLast('/', "")
            if (rel.isBlank()) "External Storage ($vol)" else "External Storage ($vol) / $rel"
        }
        else -> "Device Storage"
    }
}
