package com.example.ui.globalchainage

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import com.example.globalchainage.AlignmentSampleInspection
import com.example.globalchainage.CentrelineGenerator
import com.example.globalchainage.CentrelineResult
import com.example.globalchainage.ChainageCorrectionMethod
import com.example.globalchainage.ChainageGenerationConfig
import com.example.globalchainage.ChainageIntervalPreset
import com.example.globalchainage.ConversionHistoryRecord
import com.example.globalchainage.ConvertedAlignmentResult
import com.example.globalchainage.ConverterPrimaryMode
import com.example.globalchainage.CorrectionReferencePoint
import com.example.globalchainage.ExportValidationReport
import com.example.globalchainage.ExportedAlignmentArtifact
import com.example.globalchainage.ExtrapolationRule
import com.example.globalchainage.GlobalChainageCorrectionEngine
import com.example.globalchainage.GlobalCorrectionHistoryRepository
import com.example.globalchainage.GlobalCorrectionModel
import com.example.globalchainage.GlobalCorrectionModelType
import com.example.globalchainage.GlobalExportFormat
import com.example.globalchainage.GlobalKmlKmzExporter
import com.example.globalchainage.GlobalKmlKmzParser
import com.example.globalchainage.ImportedAlignmentPackage
import com.example.globalchainage.ReferenceLocationSource
import com.example.globalchainage.ReferenceValidationStatus
import com.example.globalchainage.ValidationRangeConfig
import com.example.globalchainage.ValidationRangePreset
import com.example.globalchainage.ValidationRangeSummary
import com.example.globalchainage.formatFileSizeReadable
import com.example.globalchainage.formatLengthKmReadable
import com.example.globalchainage.formatSignedMetres
import com.example.location.LocationState
import com.example.model.Chainage
import com.example.model.GeoPoint
import com.example.model.ManagedProject
import com.example.ui.theme.CtecsTheme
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

/**
 * Independent Screen: "Global Chainage Correction & KMZ Converter".
 *
 * Simple 2-Step Workflow:
 *  Step 1: Upload KMZ / KML (safe streaming parser + metadata summary)
 *  Step 2: Convert ->
 *      Option 1: Export KMZ – Direct Conversion (Standard KMZ & CTECS-Compatible KMZ, no chainage change)
 *      Option 2: Chainage Correction & Calibration ->
 *          - Method A: Manual Global Correction (Existing -> Actual, dynamic +/- offset, preview, apply, export)
 *          - Method B: Location-Based Global Correction (GPS/Map centreline match, multi-point comparison table,
 *                      outlier review / consistent confirmation / variable correction, map preview, apply, export)
 *
 * Completely isolated from existing Project Management, KMZ/KML Management, and Local Chainage Calibration.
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

    var activeTab by remember { mutableIntStateOf(0) } // 0 = Converter, 1 = History
    var importedPackage by remember { mutableStateOf(initialPackage) }
    var primaryMode by remember { mutableStateOf(ConverterPrimaryMode.CHAINAGE_CORRECTION) }
    var correctionMethod by remember { mutableStateOf(ChainageCorrectionMethod.LOCATION_BASED) }

    var centreline by remember { mutableStateOf<CentrelineResult?>(null) }

    // Option 1: Direct Export state
    var directStandardArtifact by remember { mutableStateOf<ExportedAlignmentArtifact?>(null) }
    var directCtecsArtifact by remember { mutableStateOf<ExportedAlignmentArtifact?>(null) }

    // Method A: Manual Global Correction state
    var manualExistingInput by remember { mutableStateOf("") }
    var manualActualInput by remember { mutableStateOf("") }
    var manualCalculatedExistingMetres by remember { mutableStateOf<Long?>(null) }
    var manualCalculatedActualMetres by remember { mutableStateOf<Long?>(null) }

    // Method B: Location-Based Correction state
    var references by remember { mutableStateOf<List<CorrectionReferencePoint>>(emptyList()) }
    var consistencyToleranceMetres by remember { mutableDoubleStateOf(GlobalChainageCorrectionEngine.DEFAULT_CONSISTENCY_TOLERANCE_METRES) }
    var extrapolationRule by remember { mutableStateOf(ExtrapolationRule.LEAVE_UNVERIFIED_OUTSIDE_RANGE) }
    var rangeConfig by remember { mutableStateOf(ValidationRangeConfig(preset = ValidationRangePreset.ENTIRE_ALIGNMENT)) }
    var customStartInput by remember { mutableStateOf("") }
    var customEndInput by remember { mutableStateOf("") }
    var showAdvancedRange by remember { mutableStateOf(false) }

    var pendingLat by remember { mutableStateOf<Double?>(null) }
    var pendingLon by remember { mutableStateOf<Double?>(null) }
    var pendingGpsAccuracy by remember { mutableStateOf<Float?>(null) }
    var pendingLocationSource by remember { mutableStateOf(ReferenceLocationSource.LIVE_GPS) }
    var pendingMatchResult by remember { mutableStateOf<GlobalChainageCorrectionEngine.CoordinateMatchResult?>(null) }
    var actualChainageInput by remember { mutableStateOf("") }
    var referenceLabelInput by remember { mutableStateOf("") }
    var editingReferenceId by remember { mutableStateOf<String?>(null) }

    // Interactive map state
    var mapPickMode by remember { mutableStateOf(false) }
    var showCorrectedLabelsOnMap by remember { mutableStateOf(true) }
    var selectedInspection by remember { mutableStateOf<AlignmentSampleInspection?>(null) }

    // Conversion, undo, export, history & status state
    var convertedResult by remember { mutableStateOf<ConvertedAlignmentResult?>(null) }
    var exportedArtifacts by remember { mutableStateOf<Map<GlobalExportFormat, ExportedAlignmentArtifact>>(emptyMap()) }
    var historyRecords by remember { mutableStateOf<List<ConversionHistoryRecord>>(emptyList()) }
    var statusBanner by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var isBusy by remember { mutableStateOf(false) }
    var loadProgressFileName by remember { mutableStateOf<String?>(null) }
    var loadProgressStage by remember { mutableStateOf<String?>(null) }
    var loadProgressPercent by remember { mutableIntStateOf(0) }
    var activeLoadJob by remember { mutableStateOf<Job?>(null) }
    val loadCancelled = remember { AtomicBoolean(false) }

    var showGeometryPickerDialog by remember { mutableStateOf(false) }
    var showApplyConfirmDialog by remember { mutableStateOf(false) }
    var showProjectImportDialog by remember { mutableStateOf(false) }
    var projectImportDirectMode by remember { mutableStateOf(false) }
    var showRangeValidationFeedback by remember { mutableStateOf<String?>(null) }

    // Automatic Chainage Generation along Single Centreline config
    var chainageConfig by remember { mutableStateOf(ChainageGenerationConfig()) }
    var customIntervalInput by remember { mutableStateOf("200") }
    var manualStartChainageInput by remember { mutableStateOf("") }

    // Pending Android SAF Save-to-Storage state
    var pendingSaveFormat by remember { mutableStateOf<GlobalExportFormat?>(null) }
    var pendingSaveDirectCtecs by remember { mutableStateOf<Boolean?>(null) }

    LaunchedEffect(Unit) {
        historyRecords = withContext(Dispatchers.IO) { historyRepo.loadHistory() }
    }

    // Auto-prepare centreline when user switches to Manual Global Correction so manual flow is instant & simple
    LaunchedEffect(importedPackage, primaryMode, correctionMethod) {
        val pkg = importedPackage
        if (pkg != null && primaryMode == ConverterPrimaryMode.CHAINAGE_CORRECTION &&
            correctionMethod == ChainageCorrectionMethod.MANUAL_GLOBAL && centreline == null
        ) {
            val autoCl = withContext(Dispatchers.Default) {
                CentrelineGenerator.approveCentreline(CentrelineGenerator.generateCentreline(pkg))
            }
            if (centreline == null) {
                centreline = autoCl
            }
            if (manualExistingInput.isBlank() && pkg.existingStartChainage != null) {
                manualExistingInput = pkg.existingStartChainage.format()
            }
        }
    }

    // Derived validated references for Location-Based mode
    val validatedReferences = remember(references, consistencyToleranceMetres) {
        GlobalChainageCorrectionEngine.validateReferences(references, consistencyToleranceMetres)
    }

    // Active correction model depending on selected method (Method A Manual vs Method B Location-Based)
    val locationModel: GlobalCorrectionModel? = remember(
        importedPackage,
        centreline,
        validatedReferences,
        consistencyToleranceMetres,
        extrapolationRule
    ) {
        val pkg = importedPackage
        val cl = centreline
        if (pkg != null && cl != null && validatedReferences.isNotEmpty()) {
            GlobalChainageCorrectionEngine.buildGlobalModel(
                pkg = pkg,
                centreline = cl,
                references = validatedReferences,
                consistencyToleranceMetres = consistencyToleranceMetres,
                extrapolationRule = extrapolationRule
            )
        } else null
    }

    val manualModel: GlobalCorrectionModel? = remember(
        importedPackage,
        centreline,
        manualCalculatedExistingMetres,
        manualCalculatedActualMetres
    ) {
        val pkg = importedPackage
        val cl = centreline
        val ex = manualCalculatedExistingMetres
        val act = manualCalculatedActualMetres
        if (pkg != null && cl != null && ex != null && act != null) {
            GlobalChainageCorrectionEngine.buildManualGlobalModel(
                pkg = pkg,
                centreline = cl,
                existingChainageMetres = ex,
                actualChainageMetres = act
            )
        } else null
    }

    val activeModel: GlobalCorrectionModel? = when (correctionMethod) {
        ChainageCorrectionMethod.MANUAL_GLOBAL -> manualModel
        ChainageCorrectionMethod.LOCATION_BASED -> locationModel
    }

    val previewStations: List<AlignmentPreviewStation> = remember(importedPackage, centreline, activeModel) {
        val pkg = importedPackage
        val cl = centreline
        val mdl = activeModel
        if (pkg != null && cl != null && mdl != null && cl.points.size >= 2) {
            GlobalChainageCorrectionEngine.buildAlignmentPreviewStations(pkg, cl, mdl, maxStations = 8)
        } else emptyList()
    }

    val validationRangeSummary: ValidationRangeSummary? = remember(
        importedPackage,
        centreline,
        validatedReferences,
        locationModel,
        rangeConfig
    ) {
        val pkg = importedPackage
        val cl = centreline
        if (pkg != null && cl != null && cl.points.size >= 2) {
            GlobalChainageCorrectionEngine.evaluateValidationRange(
                pkg = pkg,
                centreline = cl,
                references = validatedReferences,
                model = locationModel,
                config = rangeConfig
            )
        } else null
    }

    fun cancelActiveLoad() {
        loadCancelled.set(true)
        activeLoadJob?.cancel()
        activeLoadJob = null
        isBusy = false
        loadProgressFileName = null
        loadProgressStage = null
        loadProgressPercent = 0
        statusBanner = "File loading cancelled." to false
    }

    fun resetSessionToOriginal() {
        references = emptyList()
        convertedResult = null
        exportedArtifacts = emptyMap()
        directStandardArtifact = null
        directCtecsArtifact = null
        manualExistingInput = importedPackage?.existingStartChainage?.format().orEmpty()
        manualActualInput = ""
        manualCalculatedExistingMetres = null
        manualCalculatedActualMetres = null
        chainageConfig = ChainageGenerationConfig()
        customIntervalInput = "200"
        manualStartChainageInput = ""
        pendingLat = null
        pendingLon = null
        pendingMatchResult = null
        actualChainageInput = ""
        referenceLabelInput = ""
        editingReferenceId = null
        selectedInspection = null
        showRangeValidationFeedback = null
        statusBanner = "Reset to original uploaded file." to false
    }

    fun removeUploadedFile() {
        cancelActiveLoad()
        importedPackage = null
        centreline = null
        references = emptyList()
        convertedResult = null
        exportedArtifacts = emptyMap()
        directStandardArtifact = null
        directCtecsArtifact = null
        manualExistingInput = ""
        manualActualInput = ""
        manualCalculatedExistingMetres = null
        manualCalculatedActualMetres = null
        chainageConfig = ChainageGenerationConfig()
        customIntervalInput = "200"
        manualStartChainageInput = ""
        pendingLat = null
        pendingLon = null
        pendingMatchResult = null
        actualChainageInput = ""
        referenceLabelInput = ""
        editingReferenceId = null
        selectedInspection = null
        showRangeValidationFeedback = null
        statusBanner = "File removed. Select a KML or KMZ file to begin." to false
    }

    fun loadAlignmentFileStreaming(
        file: File,
        fileName: String,
        isRedirectedFromImport: Boolean,
        deleteFileAfterLoadFailureOrCancel: Boolean = false
    ) {
        activeLoadJob?.cancel()
        loadCancelled.set(false)
        isBusy = true
        statusBanner = null
        loadProgressFileName = fileName
        loadProgressStage = "Preparing $fileName..."
        loadProgressPercent = 6

        activeLoadJob = scope.launch {
            val result = try {
                withContext(Dispatchers.IO) {
                    GlobalKmlKmzParser.parseFile(
                        file = file,
                        fileName = fileName,
                        onProgress = { stage, pct ->
                            scope.launch {
                                if (!loadCancelled.get()) {
                                    loadProgressStage = stage
                                    loadProgressPercent = pct
                                }
                            }
                        },
                        isCancelled = { loadCancelled.get() }
                    )
                }
            } catch (_: CancellationException) {
                if (deleteFileAfterLoadFailureOrCancel) runCatching { file.delete() }
                isBusy = false
                loadProgressFileName = null
                loadProgressStage = null
                loadProgressPercent = 0
                statusBanner = "File loading cancelled." to false
                return@launch
            } catch (e: Exception) {
                Result.failure(e)
            }

            isBusy = false
            loadProgressFileName = null
            loadProgressStage = null
            loadProgressPercent = 0
            activeLoadJob = null

            if (result.isSuccess) {
                val loadedPkg = result.getOrThrow()
                importedPackage = loadedPkg
                centreline = null
                references = emptyList()
                convertedResult = null
                exportedArtifacts = emptyMap()
                directStandardArtifact = null
                directCtecsArtifact = null
                manualExistingInput = loadedPkg.existingStartChainage?.format().orEmpty()
                manualActualInput = ""
                manualCalculatedExistingMetres = null
                manualCalculatedActualMetres = null
                pendingLat = null
                pendingLon = null
                pendingMatchResult = null
                selectedInspection = null
                showRangeValidationFeedback = null
                statusBanner = if (isRedirectedFromImport) {
                    "Loaded '${loadedPkg.fileName}' into KMZ Converter. Choose Direct Export or Chainage Correction." to false
                } else {
                    "Uploaded '${loadedPkg.fileName}'. Choose Direct Export or Chainage Correction." to false
                }
            } else {
                if (deleteFileAfterLoadFailureOrCancel) runCatching { file.delete() }
                statusBanner = (result.exceptionOrNull()?.message ?: "Failed to upload KML/KMZ file.") to true
            }
        }
    }

    LaunchedEffect(pendingFile, pendingFileName) {
        val file = pendingFile
        if (file != null && file.exists()) {
            val resolvedName = pendingFileName?.takeIf { it.isNotBlank() } ?: file.name
            onPendingFileConsumed()
            loadAlignmentFileStreaming(
                file = file,
                fileName = resolvedName,
                isRedirectedFromImport = true,
                deleteFileAfterLoadFailureOrCancel = false
            )
        }
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        activeLoadJob?.cancel()
        loadCancelled.set(false)
        isBusy = true
        statusBanner = null
        loadProgressFileName = resolveDisplayName(context, uri) ?: "alignment.kmz"
        loadProgressStage = "Reading selected file..."
        loadProgressPercent = 4

        activeLoadJob = scope.launch {
            val fileName = resolveDisplayName(context, uri) ?: "alignment.kmz"
            val copyResult = try {
                withContext(Dispatchers.IO) {
                    val tempDir = File(context.cacheDir, "converter_imports").apply { mkdirs() }
                    val ext = if (fileName.endsWith(".kml", ignoreCase = true)) ".kml" else ".kmz"
                    val staged = File(tempDir, "conv_${UUID.randomUUID()}$ext")
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(staged).use { output ->
                            val buf = ByteArray(32 * 1024)
                            while (true) {
                                if (loadCancelled.get()) throw CancellationException("Import cancelled.")
                                val r = input.read(buf)
                                if (r <= 0) break
                                output.write(buf, 0, r)
                            }
                            output.flush()
                        }
                    } ?: return@withContext Result.failure<File>(
                        IllegalArgumentException("Unable to read selected file.")
                    )
                    Result.success(staged)
                }
            } catch (_: CancellationException) {
                isBusy = false
                loadProgressFileName = null
                loadProgressStage = null
                loadProgressPercent = 0
                statusBanner = "File loading cancelled." to false
                return@launch
            } catch (e: Exception) {
                Result.failure(e)
            }

            if (copyResult.isSuccess) {
                loadAlignmentFileStreaming(
                    file = copyResult.getOrThrow(),
                    fileName = fileName,
                    isRedirectedFromImport = false,
                    deleteFileAfterLoadFailureOrCancel = true
                )
            } else {
                isBusy = false
                loadProgressFileName = null
                loadProgressStage = null
                loadProgressPercent = 0
                statusBanner = (copyResult.exceptionOrNull()?.message ?: "Failed to read selected file.") to true
            }
        }
    }

    fun handleSafSaveResult(uri: Uri?) {
        val targetFormat = pendingSaveFormat
        val directCtecs = pendingSaveDirectCtecs
        pendingSaveFormat = null
        pendingSaveDirectCtecs = null
        if (uri == null) {
            statusBanner = "Save cancelled — file was not written." to false
            return
        }
        val pkg = importedPackage ?: return
        isBusy = true
        scope.launch {
            val saveRes = withContext(Dispatchers.IO) {
                runCatching {
                    val savedName = resolveDisplayName(context, uri)
                    val locationLabel = resolveStorageLocationDisplay(uri)
                    if (directCtecs != null) {
                        val fileName = savedName ?: GlobalKmlKmzExporter.buildDirectExportFileName(pkg.baseName, directCtecs)
                        val bytes = GlobalKmlKmzExporter.generateDirectExportBytes(pkg, centreline, directCtecs)
                        context.contentResolver.openOutputStream(uri, "wt")?.use { out ->
                            out.write(bytes)
                            out.flush()
                        } ?: throw IllegalStateException("Android storage denied write access to the selected folder.")
                        val mirror = File(historyRepo.exportsDirectory.apply { mkdirs() }, fileName)
                        runCatching { mirror.writeBytes(bytes) }
                        val format = if (directCtecs) GlobalExportFormat.CTECS_COMPATIBLE_KMZ else GlobalExportFormat.STANDARD_KMZ
                        ExportedAlignmentArtifact(
                            format = format,
                            fileName = fileName,
                            filePath = mirror.absolutePath,
                            fileSizeBytes = bytes.size.toLong(),
                            exportedAtMs = System.currentTimeMillis(),
                            ctecsParserValidated = true,
                            validationSummary = "Saved to $locationLabel",
                            savedLocationDisplay = locationLabel,
                            savedContentUri = uri.toString()
                        )
                    } else {
                        val fmt = targetFormat ?: throw IllegalStateException("No export format selected.")
                        val converted = convertedResult ?: throw IllegalStateException("Convert alignment before saving.")
                        val fileName = savedName ?: GlobalKmlKmzExporter.buildSingleCentrelineFileName(converted.baseOutputName, fmt)
                        val bytes = GlobalKmlKmzExporter.generateExportBytes(
                            pkg = pkg,
                            converted = converted,
                            format = fmt,
                            singleCentrelineOnly = chainageConfig.cleanSingleCentrelineOnly
                        )
                        val report = GlobalKmlKmzExporter.validateExportBytes(bytes, fileName, fmt, converted)
                        if (!report.isValid) {
                            throw IllegalStateException("Validation failed before save: ${report.summary}")
                        }
                        context.contentResolver.openOutputStream(uri, "wt")?.use { out ->
                            out.write(bytes)
                            out.flush()
                        } ?: throw IllegalStateException("Android storage denied write access to the selected folder.")
                        val mirror = File(historyRepo.exportsDirectory.apply { mkdirs() }, fileName)
                        runCatching { mirror.writeBytes(bytes) }
                        ExportedAlignmentArtifact(
                            format = fmt,
                            fileName = fileName,
                            filePath = mirror.absolutePath,
                            fileSizeBytes = bytes.size.toLong(),
                            exportedAtMs = System.currentTimeMillis(),
                            ctecsParserValidated = report.isValid,
                            validationSummary = report.summary,
                            validationReport = report,
                            savedLocationDisplay = locationLabel,
                            savedContentUri = uri.toString()
                        )
                    }
                }
            }
            isBusy = false
            if (saveRes.isSuccess) {
                val art = saveRes.getOrThrow()
                if (directCtecs != null) {
                    if (directCtecs) directCtecsArtifact = art else directStandardArtifact = art
                } else {
                    exportedArtifacts = exportedArtifacts + (art.format to art)
                    convertedResult?.let { conv ->
                        historyRecords = withContext(Dispatchers.IO) {
                            historyRepo.recordExportArtifact(conv.id, art)
                        }
                    }
                }
                statusBanner = "Saved '${art.fileName}' (${formatFileSizeReadable(art.fileSizeBytes)}) to ${art.savedLocationDisplay ?: "Device Storage"}." to false
            } else {
                statusBanner = "Save failed: ${saveRes.exceptionOrNull()?.message ?: "Storage write error"}" to true
            }
        }
    }

    val saveKmlLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/vnd.google-earth.kml+xml")
    ) { uri -> handleSafSaveResult(uri) }

    val saveKmzLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/vnd.google-earth.kmz")
    ) { uri -> handleSafSaveResult(uri) }

    fun launchSaveToStorage(format: GlobalExportFormat, directCtecs: Boolean? = null) {
        val pkg = importedPackage ?: return
        pendingSaveFormat = format
        pendingSaveDirectCtecs = directCtecs
        val suggested = if (directCtecs != null) {
            GlobalKmlKmzExporter.buildDirectExportFileName(pkg.baseName, directCtecs)
        } else {
            val base = convertedResult?.baseOutputName ?: pkg.baseName
            GlobalKmlKmzExporter.buildSingleCentrelineFileName(base, format)
        }
        if (format == GlobalExportFormat.STANDARD_KML) {
            saveKmlLauncher.launch(suggested)
        } else {
            saveKmzLauncher.launch(suggested)
        }
    }

    fun exportDirectKmz(ctecsOptimized: Boolean) {
        val pkg = importedPackage ?: return
        isBusy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                GlobalKmlKmzExporter.exportDirectKmzToDirectory(
                    pkg = pkg,
                    centreline = centreline,
                    ctecsOptimized = ctecsOptimized,
                    outputDirectory = historyRepo.exportsDirectory
                )
            }
            isBusy = false
            if (result.isSuccess) {
                val art = result.getOrThrow()
                if (ctecsOptimized) {
                    directCtecsArtifact = art
                } else {
                    directStandardArtifact = art
                }
                statusBanner = "Direct KMZ exported: ${art.fileName} (${formatFileSizeReadable(art.fileSizeBytes)})" to false
            } else {
                statusBanner = "Direct KMZ export failed: ${result.exceptionOrNull()?.message ?: "unknown error"}" to true
            }
        }
    }

    fun calculateManualOffset() {
        val pkg = importedPackage ?: return
        val exParsed = GlobalChainageCorrectionEngine.parseFlexibleChainageMetres(manualExistingInput)
        val actParsed = GlobalChainageCorrectionEngine.parseFlexibleChainageMetres(manualActualInput)
        if (exParsed == null) {
            statusBanner = "Enter a valid Existing Chainage (e.g. 28+000, 28000, or 28.000)." to true
            return
        }
        if (actParsed == null) {
            statusBanner = "Enter a valid Actual Site Chainage (e.g. 42+000, 42000, or 42.000)." to true
            return
        }
        if (centreline == null) {
            centreline = CentrelineGenerator.approveCentreline(CentrelineGenerator.generateCentreline(pkg))
        }
        manualCalculatedExistingMetres = exParsed.metres
        manualCalculatedActualMetres = actParsed.metres
        convertedResult = null
        exportedArtifacts = emptyMap()
        val offset = actParsed.metres - exParsed.metres
        statusBanner = "Calculated Manual Offset: ${formatSignedMetres(offset)} (${exParsed.format()} → ${actParsed.format()}). Review preview below." to false
    }

    fun captureCurrentGpsLocation() {
        val pkg = importedPackage
        val cl = centreline
        if (pkg == null || cl == null || cl.points.size < 2) {
            statusBanner = "Generate and approve the centreline before capturing GPS." to true
            return
        }
        val pt = locationState.point
        if (pt == null) {
            statusBanner = "Waiting for live GPS fix. Enable Location or tap 'Pick on Map'." to true
            return
        }
        pendingLat = pt.latitude
        pendingLon = pt.longitude
        pendingGpsAccuracy = locationState.accuracy
        pendingLocationSource = ReferenceLocationSource.LIVE_GPS
        pendingMatchResult = GlobalChainageCorrectionEngine.matchCoordinateToAlignment(pkg, cl, pt)
        mapPickMode = false
        statusBanner = "GPS matched (±${String.format(Locale.US, "%.1f", locationState.accuracy)} m). Enter Actual Site Chainage." to false
    }

    fun addOrUpdateReferencePoint() {
        val pkg = importedPackage ?: return
        val cl = centreline ?: return
        val lat = pendingLat
        val lon = pendingLon
        if (lat == null || lon == null) {
            statusBanner = "Tap 'Get Current Location' or select a point on the map first." to true
            return
        }
        val parsedActual = GlobalChainageCorrectionEngine.parseFlexibleChainageMetres(actualChainageInput)
        if (parsedActual == null) {
            statusBanner = "Enter a valid Actual Site Chainage (e.g. 41+000, 41000, or 41.000)." to true
            return
        }

        val editId = editingReferenceId
        if (editId != null) {
            val match = GlobalChainageCorrectionEngine.matchCoordinateToAlignment(pkg, cl, GeoPoint(lat, lon))
            references = references.map { existing ->
                if (existing.id == editId) {
                    existing.copy(
                        label = referenceLabelInput.trim().ifBlank { existing.label },
                        latitude = lat,
                        longitude = lon,
                        gpsAccuracyMetres = pendingGpsAccuracy,
                        locationSource = pendingLocationSource,
                        existingFileChainageMetres = match.existingFileChainageMetres,
                        actualSiteChainageMetres = parsedActual.metres,
                        distanceAlongCentrelineMetres = match.distanceAlongCentrelineMetres,
                        lateralDistanceMetres = match.lateralDistanceMetres,
                        matchedCarriageway = match.matchedCarriageway,
                        snappedPoint = match.snappedPoint,
                        timestampMs = System.currentTimeMillis()
                    )
                } else existing
            }
            editingReferenceId = null
            statusBanner = "Updated reference point." to false
        } else {
            val newRef = GlobalChainageCorrectionEngine.createReferencePoint(
                pkg = pkg,
                centreline = cl,
                latitude = lat,
                longitude = lon,
                gpsAccuracyMetres = pendingGpsAccuracy,
                locationSource = pendingLocationSource,
                actualSiteChainageMetres = parsedActual.metres,
                label = referenceLabelInput.trim().takeIf { it.isNotBlank() } ?: "Point ${references.size + 1}",
                existingReferenceCount = references.size
            )
            references = references + newRef
            statusBanner = "Added ${newRef.label}: ${newRef.existingChainage.format()} → ${newRef.actualChainage.format()} (${newRef.formattedOffset})" to false
        }

        convertedResult = null
        exportedArtifacts = emptyMap()
        actualChainageInput = ""
        referenceLabelInput = ""
    }

    fun executeApplyGlobalCorrection(modelOverride: GlobalCorrectionModel? = null) {
        val pkg = importedPackage ?: return
        val cl = centreline ?: return
        val mdl = modelOverride ?: activeModel ?: return
        val approvedModel = mdl.copy(isApprovedByUser = true)
        val effectiveConfig = chainageConfig.copy(direction = cl.direction)
        val res = GlobalChainageCorrectionEngine.applyGlobalCorrection(
            pkg = pkg,
            centreline = cl,
            model = approvedModel,
            allowReapplyOnPreviouslyCorrectedFile = pkg.alreadyGlobalCorrected,
            chainageConfig = effectiveConfig
        )
        if (res.isSuccess) {
            val converted = res.getOrThrow()
            convertedResult = converted
            exportedArtifacts = emptyMap()
            val isZero = approvedModel.isManualGlobalModel && (approvedModel.constantOffsetMetres == 0L)
            statusBanner = if (isZero) {
                "Single centreline ready (${converted.correctedStartChainage.format()} → ${converted.correctedEndChainage.format()}, ${converted.correctedPlacemarks.size} stations). Export below." to false
            } else {
                "Global correction applied (${converted.correctedStartChainage.format()} → ${converted.correctedEndChainage.format()}). Ready to export." to false
            }

            val gpsAccValues = approvedModel.sortedVerifiedReferences.mapNotNull { it.gpsAccuracyMetres }
            val avgAcc = if (gpsAccValues.isNotEmpty()) gpsAccValues.average().toFloat() else null
            val offsetSummary = when {
                isZero -> "0 m (Single Centreline)"
                approvedModel.modelType == GlobalCorrectionModelType.CONSTANT_GLOBAL_OFFSET ->
                    formatSignedMetres(approvedModel.constantOffsetMetres ?: 0L)
                else ->
                    "${formatSignedMetres(approvedModel.minOffsetMetres)} to ${formatSignedMetres(approvedModel.maxOffsetMetres)}"
            }
            val methodLabel = when {
                isZero -> "Single Centreline Conversion"
                approvedModel.isManualGlobalModel -> "Manual Global Correction"
                else -> approvedModel.modelType.label
            }
            val refSummaries = when {
                isZero -> listOf("Centreline: ${cl.sourceType.label} (${formatLengthKmReadable(cl.totalLengthMetres)})")
                approvedModel.isManualGlobalModel -> {
                    val ex = manualCalculatedExistingMetres ?: 0L
                    val act = manualCalculatedActualMetres ?: 0L
                    listOf("Manual: ${Chainage(ex).format()} → ${Chainage(act).format()} (${formatSignedMetres(act - ex)})")
                }
                else -> approvedModel.sortedVerifiedReferences.map {
                    "${it.label}: ${it.existingChainage.format()} → ${it.actualChainage.format()} (${it.formattedOffset})"
                }
            }
            val record = ConversionHistoryRecord(
                id = converted.id,
                originalFileName = pkg.fileName,
                convertedFileName = GlobalKmlKmzExporter.buildSingleCentrelineFileName(converted.baseOutputName, GlobalExportFormat.CTECS_COMPATIBLE_KMZ),
                existingRangeLabel = "${converted.originalStartChainage.format()} – ${converted.originalEndChainage.format()}",
                correctedRangeLabel = "${converted.correctedStartChainage.format()} – ${converted.correctedEndChainage.format()}",
                modelTypeLabel = methodLabel,
                offsetSummary = offsetSummary,
                validationRangeLabel = if (approvedModel.isManualGlobalModel) "Entire Alignment" else (validationRangeSummary?.preset?.label ?: ValidationRangePreset.ENTIRE_ALIGNMENT.label),
                centrelineStatus = cl.sourceType.label,
                averageGpsAccuracyMetres = avgAcc,
                referenceCount = if (isZero) 0 else if (approvedModel.isManualGlobalModel) 1 else approvedModel.sortedVerifiedReferences.size,
                referenceSummaries = refSummaries,
                exportFormats = emptyList(),
                validationStatus = if (converted.chainageProgressionValid) "Validated" else "Review Required",
                createdAtMs = converted.appliedAtMs
            )
            scope.launch {
                historyRecords = withContext(Dispatchers.IO) { historyRepo.saveRecord(record) }
            }
        } else {
            statusBanner = (res.exceptionOrNull()?.message ?: "Unable to convert alignment.") to true
        }
    }

    fun executeSingleCentrelineConversion() {
        val pkg = importedPackage ?: return
        val effectiveCl = centreline ?: CentrelineGenerator.approveCentreline(CentrelineGenerator.generateCentreline(pkg)).also {
            centreline = it
        }
        val identityModel = GlobalChainageCorrectionEngine.buildIdentitySingleCentrelineModel(effectiveCl)
        if (identityModel == null) {
            statusBanner = "Generate a valid centreline before converting." to true
            return
        }
        executeApplyGlobalCorrection(modelOverride = identityModel)
    }

    fun exportConvertedFile(format: GlobalExportFormat) {
        val pkg = importedPackage ?: return
        val converted = convertedResult ?: return
        isBusy = true
        scope.launch {
            val suggestedName = GlobalKmlKmzExporter.buildSingleCentrelineFileName(converted.baseOutputName, format)
            val result = withContext(Dispatchers.IO) {
                GlobalKmlKmzExporter.exportToDirectory(
                    pkg = pkg,
                    converted = converted,
                    format = format,
                    outputDirectory = historyRepo.exportsDirectory,
                    customFileName = suggestedName,
                    singleCentrelineOnly = chainageConfig.cleanSingleCentrelineOnly
                )
            }
            isBusy = false
            if (result.isSuccess) {
                val artifact = result.getOrThrow()
                exportedArtifacts = exportedArtifacts + (format to artifact)
                historyRecords = withContext(Dispatchers.IO) {
                    historyRepo.recordExportArtifact(converted.id, artifact)
                }
                statusBanner = "Exported ${artifact.fileName} (${formatFileSizeReadable(artifact.fileSizeBytes)}) • Validated" to false
            } else {
                statusBanner = "Export failed: ${result.exceptionOrNull()?.message ?: "unknown error"}" to true
            }
        }
    }

    fun shareExportedFile(filePath: String, fileName: String, contentUriStr: String? = null) {
        runCatching {
            val uri = if (!contentUriStr.isNullOrBlank()) {
                Uri.parse(contentUriStr)
            } else {
                val file = File(filePath)
                if (!file.exists()) {
                    statusBanner = "File not found on storage. Please re-export." to true
                    return
                }
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            }
            val mime = if (fileName.endsWith(".kmz", ignoreCase = true)) {
                "application/vnd.google-earth.kmz"
            } else {
                "application/vnd.google-earth.kml+xml"
            }
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, fileName)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, "Share $fileName"))
        }.onFailure {
            statusBanner = "Unable to open share sheet: ${it.message}" to true
        }
    }

    fun reopenExportedFile(artifact: ExportedAlignmentArtifact) {
        runCatching {
            val uri = if (!artifact.savedContentUri.isNullOrBlank()) {
                Uri.parse(artifact.savedContentUri)
            } else {
                val file = File(artifact.filePath)
                if (!file.exists()) {
                    statusBanner = "File not found on storage. Please re-export." to true
                    return
                }
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            }
            val mime = if (artifact.fileName.endsWith(".kmz", ignoreCase = true)) {
                "application/vnd.google-earth.kmz"
            } else {
                "application/vnd.google-earth.kml+xml"
            }
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(viewIntent, "Open ${artifact.fileName}"))
        }.onFailure {
            statusBanner = "No viewer app found on device. Use Share or Save to Storage." to true
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .testTag("global_chainage_correction_screen")
    ) {
        // Minimalist Top App Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.size(40.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = colors.textPrimary
                )
            }
            Column(modifier = Modifier.weight(1f).padding(start = 4.dp)) {
                Text(
                    text = "KMZ / KML Converter",
                    color = colors.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Global Chainage Correction & KMZ Converter",
                    color = colors.textMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (importedPackage != null) {
                IconButton(
                    onClick = { resetSessionToOriginal() },
                    modifier = Modifier.size(38.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Reset to original",
                        tint = colors.textSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // Compact Top Tab Selector (Converter / History)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 4.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(colors.surface)
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            TabPill(
                label = "Converter",
                icon = Icons.Default.Tune,
                selected = activeTab == 0,
                modifier = Modifier.weight(1f).testTag("gcc_tab_converter"),
                onClick = { activeTab = 0 }
            )
            TabPill(
                label = "History (${historyRecords.size})",
                icon = Icons.Default.History,
                selected = activeTab == 1,
                modifier = Modifier.weight(1f).testTag("gcc_tab_history"),
                onClick = { activeTab = 1 }
            )
        }

        // Compact Status Banner
        if (statusBanner != null) {
            val (msg, isErr) = statusBanner!!
            val tint = if (isErr) colors.error else colors.success
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(tint.copy(alpha = 0.14f))
                    .border(1.dp, tint.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (isErr) Icons.Default.Warning else Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = tint,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = msg,
                    color = colors.textPrimary,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Background Streaming Progress Card with Cancel
        val activeLoadStage = loadProgressStage
        if (activeLoadStage != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.surface)
                    .border(1.dp, colors.accent.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .testTag("gcc_load_progress_card")
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = loadProgressFileName ?: "Loading alignment...",
                            color = colors.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "$activeLoadStage (${loadProgressPercent}%)",
                            color = colors.textMuted,
                            fontSize = 11.sp
                        )
                    }
                    TextButton(
                        onClick = { cancelActiveLoad() },
                        modifier = Modifier.testTag("gcc_cancel_load_button")
                    ) {
                        Text("Cancel", color = colors.error, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { (loadProgressPercent / 100f).coerceIn(0.05f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp)),
                    color = colors.accent,
                    trackColor = colors.secondarySurface
                )
            }
        }

        if (activeTab == 1) {
            HistoryListContent(
                records = historyRecords,
                onShareFile = { path, name -> shareExportedFile(path, name) },
                onDeleteRecord = { id ->
                    scope.launch {
                        historyRecords = withContext(Dispatchers.IO) { historyRepo.deleteRecord(id) }
                    }
                }
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 14.dp)
                    .testTag("gcc_converter_list"),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item { Spacer(modifier = Modifier.height(2.dp)) }

                // =============================================================
                // OPTION 1: UPLOAD KMZ / KML (Native Android Storage Access Framework)
                // =============================================================
                item {
                    SectionCard(
                        stepNumber = "1",
                        title = "Upload KMZ / KML",
                        subtitle = "Browse Internal Storage, Downloads, Documents, or SD Card"
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { filePickerLauncher.launch(arrayOf("*/*")) },
                                enabled = !isBusy,
                                colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.weight(1f).testTag("gcc_import_button")
                            ) {
                                Icon(Icons.Default.FileUpload, contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (importedPackage == null) "Select KML / KMZ" else "Change File",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            if (importedPackage != null) {
                                OutlinedButton(
                                    onClick = { removeUploadedFile() },
                                    enabled = !isBusy,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.testTag("gcc_remove_file_button")
                                ) {
                                    Icon(Icons.Default.Close, contentDescription = null, tint = colors.error, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Remove", color = colors.error, fontSize = 12.sp)
                                }
                            }
                        }

                        val pkg = importedPackage
                        if (pkg != null) {
                            Spacer(modifier = Modifier.height(10.dp))
                            val formatLabel = if (pkg.isKmz) "KMZ Archive" else "KML XML"
                            val validationLabel = if (pkg.parseWarnings.isEmpty()) "Valid & Ready" else "Valid (${pkg.parseWarnings.size} note)"
                            InfoGrid(
                                items = listOf(
                                    "File" to pkg.fileName,
                                    "Format & Size" to "$formatLabel • ${formatFileSizeReadable(pkg.fileSizeBytes)}",
                                    "Detected Alignment" to "${pkg.carriagewaySummary} (${formatLengthKmReadable(pkg.estimatedLengthMetres)})",
                                    "Existing Chainage" to if (pkg.existingStartChainage != null && pkg.existingEndChainage != null) {
                                        "${pkg.existingStartChainage.format()} → ${pkg.existingEndChainage.format()} (${pkg.chainagePlacemarks.size} pts)"
                                    } else {
                                        "None — Auto-Generate Ready"
                                    },
                                    "Centreline" to if (pkg.hasExistingCentreline) "Existing Detected" else "Single Centreline Ready",
                                    "Validation" to validationLabel
                                )
                            )
                            if (pkg.alreadyGlobalCorrected) {
                                Spacer(modifier = Modifier.height(8.dp))
                                WarningInlineBox(
                                    text = "Previously corrected file detected (${pkg.previousCorrectionNote ?: "CTECS Global Correction"}). Use the original source file to avoid duplicate offsets."
                                )
                            }
                            pkg.parseWarnings.forEach { warn ->
                                Spacer(modifier = Modifier.height(6.dp))
                                WarningInlineBox(text = warn)
                            }
                        }
                    }
                }

                // =============================================================
                // OPTION 2: CONVERT KMZ – GLOBAL CHAINAGE CORRECTION & CALIBRATION
                // =============================================================
                val pkg = importedPackage
                item {
                    SectionCard(
                        stepNumber = "2",
                        title = "Convert KMZ – Global Chainage Correction & Calibration",
                        subtitle = "Generate one clean centreline, set chainages, calibrate, and export"
                    ) {
                        if (pkg == null) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(colors.secondarySurface)
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Route, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Upload a KML or KMZ file above to generate a single continuous centreline, configure chainages, or calibrate offsets.",
                                    color = colors.textMuted,
                                    fontSize = 12.sp
                                )
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                ModeOptionCard(
                                    title = "Export KMZ",
                                    subtitle = "Direct Conversion",
                                    selected = primaryMode == ConverterPrimaryMode.DIRECT_EXPORT,
                                    modifier = Modifier.weight(1f).testTag("gcc_mode_direct"),
                                    onClick = { primaryMode = ConverterPrimaryMode.DIRECT_EXPORT }
                                )
                                ModeOptionCard(
                                    title = "Chainage Correction",
                                    subtitle = "Centreline & Calibration",
                                    selected = primaryMode == ConverterPrimaryMode.CHAINAGE_CORRECTION,
                                    modifier = Modifier.weight(1f).testTag("gcc_mode_correction"),
                                    onClick = { primaryMode = ConverterPrimaryMode.CHAINAGE_CORRECTION }
                                )
                            }

                            // Option 1: Direct KMZ Conversion (No chainage modification)
                            if (primaryMode == ConverterPrimaryMode.DIRECT_EXPORT) {
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    text = "Converts KML to KMZ or repackages KMZ preserving original chainages, coordinates, folders, and placemarks without modifying chainages.",
                                    color = colors.textSecondary,
                                    fontSize = 12.sp
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    ExportActionRow(
                                        format = GlobalExportFormat.STANDARD_KMZ,
                                        titleOverride = "Standard KMZ (Direct)",
                                        suggestedName = GlobalKmlKmzExporter.buildDirectExportFileName(pkg.baseName, ctecsOptimized = false),
                                        artifact = directStandardArtifact,
                                        enabled = !isBusy,
                                        testTag = "gcc_direct_export_kmz_button",
                                        saveTestTag = "gcc_direct_save_kmz_button",
                                        onExport = { exportDirectKmz(ctecsOptimized = false) },
                                        onSaveToStorage = { launchSaveToStorage(GlobalExportFormat.STANDARD_KMZ, directCtecs = false) },
                                        onShare = { art -> shareExportedFile(art.filePath, art.fileName, art.savedContentUri) },
                                        onReopen = { art -> reopenExportedFile(art) }
                                    )
                                    ExportActionRow(
                                        format = GlobalExportFormat.CTECS_COMPATIBLE_KMZ,
                                        titleOverride = "CTECS-Compatible KMZ (Direct)",
                                        suggestedName = GlobalKmlKmzExporter.buildDirectExportFileName(pkg.baseName, ctecsOptimized = true),
                                        artifact = directCtecsArtifact,
                                        enabled = !isBusy,
                                        highlight = true,
                                        testTag = "gcc_direct_export_ctecs_button",
                                        saveTestTag = "gcc_direct_save_ctecs_button",
                                        onExport = { exportDirectKmz(ctecsOptimized = true) },
                                        onSaveToStorage = { launchSaveToStorage(GlobalExportFormat.CTECS_COMPATIBLE_KMZ, directCtecs = true) },
                                        onShare = { art -> shareExportedFile(art.filePath, art.fileName, art.savedContentUri) },
                                        onReopen = { art -> reopenExportedFile(art) }
                                    )
                                }

                                if (onImportIntoActiveProject != null && activeProject != null) {
                                    Spacer(modifier = Modifier.height(10.dp))
                                    OutlinedButton(
                                        onClick = {
                                            projectImportDirectMode = true
                                            showProjectImportDialog = true
                                        },
                                        enabled = !isBusy,
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Import Direct KMZ into ${activeProject.name}", fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            } else {
                                // Option 2: Two Correction Method Selector Pills
                                Spacer(modifier = Modifier.height(10.dp))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(colors.secondarySurface)
                                        .padding(3.dp),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    MethodSegmentButton(
                                        label = "Manual Global",
                                        selected = correctionMethod == ChainageCorrectionMethod.MANUAL_GLOBAL,
                                        modifier = Modifier.weight(1f).testTag("gcc_method_manual"),
                                        onClick = {
                                            correctionMethod = ChainageCorrectionMethod.MANUAL_GLOBAL
                                            convertedResult = null
                                            exportedArtifacts = emptyMap()
                                        }
                                    )
                                    MethodSegmentButton(
                                        label = "Location-Based",
                                        selected = correctionMethod == ChainageCorrectionMethod.LOCATION_BASED,
                                        modifier = Modifier.weight(1f).testTag("gcc_method_location"),
                                        onClick = {
                                            correctionMethod = ChainageCorrectionMethod.LOCATION_BASED
                                            convertedResult = null
                                            exportedArtifacts = emptyMap()
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                // =============================================================
                // OPTION 2 — METHOD A: MANUAL GLOBAL CORRECTION
                // =============================================================
                if (pkg != null && primaryMode == ConverterPrimaryMode.CHAINAGE_CORRECTION &&
                    correctionMethod == ChainageCorrectionMethod.MANUAL_GLOBAL
                ) {
                    item {
                        SectionCard(
                            stepNumber = "A",
                            title = "Manual Global Correction",
                            subtitle = "Enter Existing & Actual chainage (28+000, 28000, or 28.000)"
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = manualExistingInput,
                                    onValueChange = {
                                        manualExistingInput = it
                                        val ex = GlobalChainageCorrectionEngine.parseFlexibleChainageMetres(it)
                                        val act = GlobalChainageCorrectionEngine.parseFlexibleChainageMetres(manualActualInput)
                                        if (ex != null && act != null) {
                                            manualCalculatedExistingMetres = ex.metres
                                            manualCalculatedActualMetres = act.metres
                                        } else {
                                            manualCalculatedExistingMetres = null
                                        }
                                        convertedResult = null
                                        exportedArtifacts = emptyMap()
                                    },
                                    label = { Text("Existing Chainage", fontSize = 11.sp) },
                                    placeholder = { Text("28+000", fontSize = 12.sp) },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f).testTag("gcc_manual_existing_input"),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = colors.accent,
                                        unfocusedBorderColor = colors.subtleSeparator,
                                        focusedTextColor = colors.textPrimary,
                                        unfocusedTextColor = colors.textPrimary
                                    )
                                )
                                OutlinedTextField(
                                    value = manualActualInput,
                                    onValueChange = {
                                        manualActualInput = it
                                        val ex = GlobalChainageCorrectionEngine.parseFlexibleChainageMetres(manualExistingInput)
                                        val act = GlobalChainageCorrectionEngine.parseFlexibleChainageMetres(it)
                                        if (ex != null && act != null) {
                                            manualCalculatedExistingMetres = ex.metres
                                            manualCalculatedActualMetres = act.metres
                                        } else {
                                            manualCalculatedActualMetres = null
                                        }
                                        convertedResult = null
                                        exportedArtifacts = emptyMap()
                                    },
                                    label = { Text("Actual Site Chainage", fontSize = 11.sp) },
                                    placeholder = { Text("42+000", fontSize = 12.sp) },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f).testTag("gcc_manual_actual_input"),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = colors.accent,
                                        unfocusedBorderColor = colors.subtleSeparator,
                                        focusedTextColor = colors.textPrimary,
                                        unfocusedTextColor = colors.textPrimary
                                    )
                                )
                            }

                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = { calculateManualOffset() },
                                    colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.weight(1f).testTag("gcc_manual_calculate_button")
                                ) {
                                    Icon(Icons.Default.Calculate, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Calculate Offset", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                                OutlinedButton(
                                    onClick = { resetSessionToOriginal() },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.testTag("gcc_manual_reset_button")
                                ) {
                                    Text("Reset", fontSize = 12.sp, color = colors.textSecondary)
                                }
                            }

                            val mdl = manualModel
                            if (mdl != null) {
                                val off = mdl.constantOffsetMetres ?: 0L
                                Spacer(modifier = Modifier.height(10.dp))
                                Surface(
                                    color = (if (off >= 0L) colors.success else colors.warning).copy(alpha = 0.14f),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .border(
                                            1.dp,
                                            (if (off >= 0L) colors.success else colors.warning).copy(alpha = 0.35f),
                                            RoundedCornerShape(10.dp)
                                        )
                                ) {
                                    Column(modifier = Modifier.padding(10.dp)) {
                                        Text(
                                            text = "Calculated Offset: ${formatSignedMetres(off)}",
                                            color = colors.textPrimary,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = mdl.summaryMessage,
                                            color = colors.textSecondary,
                                            fontSize = 11.sp
                                        )
                                    }
                                }

                                if (previewStations.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Text(
                                        text = "Preview Correction (Before → After)",
                                        color = colors.textPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    StationPreviewTable(stations = previewStations)
                                }

                                Spacer(modifier = Modifier.height(10.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (convertedResult != null) {
                                        OutlinedButton(
                                            onClick = {
                                                convertedResult = null
                                                exportedArtifacts = emptyMap()
                                                statusBanner = "Correction undone. Review values and re-apply when ready." to false
                                            },
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.testTag("gcc_undo_correction_button")
                                        ) {
                                            Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = null, modifier = Modifier.size(15.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Undo", fontSize = 12.sp)
                                        }
                                    }
                                    Button(
                                        onClick = { showApplyConfirmDialog = true },
                                        enabled = centreline != null,
                                        colors = ButtonDefaults.buttonColors(containerColor = colors.success),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.weight(1f).testTag("gcc_manual_apply_button")
                                    ) {
                                        Icon(Icons.Default.Verified, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = if (convertedResult != null) "Re-Apply Globally" else "Apply Globally",
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // =============================================================
                // OPTION 2 — METHOD B: LOCATION-BASED GLOBAL CORRECTION
                // =============================================================
                if (pkg != null && primaryMode == ConverterPrimaryMode.CHAINAGE_CORRECTION &&
                    correctionMethod == ChainageCorrectionMethod.LOCATION_BASED
                ) {
                    // Compact Centreline Preparation Card
                    item {
                        SectionCard(
                            stepNumber = "3",
                            title = "Alignment Centreline",
                            subtitle = "Required for accurate GPS chainage matching"
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = {
                                        isBusy = true
                                        scope.launch {
                                            val generated = withContext(Dispatchers.Default) {
                                                CentrelineGenerator.generateCentreline(pkg)
                                            }
                                            isBusy = false
                                            centreline = generated
                                            convertedResult = null
                                            exportedArtifacts = emptyMap()
                                            statusBanner = "Centreline ready: ${generated.sourceType.label} (${formatLengthKmReadable(generated.totalLengthMetres)})" to false
                                        }
                                    },
                                    enabled = !isBusy,
                                    colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.weight(1f).testTag("gcc_generate_centreline_button")
                                ) {
                                    Icon(Icons.Default.Route, contentDescription = null, modifier = Modifier.size(17.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (centreline == null) "Generate Centreline" else "Regenerate",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                OutlinedButton(
                                    onClick = { showGeometryPickerDialog = true },
                                    shape = RoundedCornerShape(10.dp)
                                ) {
                                    Text("Select Manual", fontSize = 12.sp, color = colors.textPrimary)
                                }
                            }

                            val cl = centreline
                            if (cl != null) {
                                Spacer(modifier = Modifier.height(8.dp))
                                InfoGrid(
                                    items = listOf(
                                        "Source" to cl.sourceType.label,
                                        "Length" to "${formatLengthKmReadable(cl.totalLengthMetres)} (${if (cl.isApproved) "Approved" else "Review"})"
                                    )
                                )
                                cl.warnings.forEach { w ->
                                    Spacer(modifier = Modifier.height(6.dp))
                                    WarningInlineBox(text = w)
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            centreline = CentrelineGenerator.reverseCentrelineDirection(cl)
                                            convertedResult = null
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Reverse", fontSize = 12.sp)
                                    }
                                    Button(
                                        onClick = {
                                            centreline = CentrelineGenerator.approveCentreline(cl)
                                            statusBanner = "Centreline approved for GPS matching." to false
                                        },
                                        enabled = !cl.isApproved && cl.points.size >= 2,
                                        colors = ButtonDefaults.buttonColors(containerColor = colors.success),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.weight(1f).testTag("gcc_approve_centreline_button")
                                    ) {
                                        Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(if (cl.isApproved) "Approved" else "Approve", fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }

                    // Automatic Chainage Generation along Single Centreline (Interval, Start Chainage, Direction, Quick Single Centreline Convert)
                    val clForCh = centreline
                    if (clForCh != null && clForCh.points.size >= 2) {
                        item {
                            ChainageGenerationCard(
                                config = chainageConfig,
                                centrelineDirection = clForCh.direction,
                                customIntervalInput = customIntervalInput,
                                manualStartInput = manualStartChainageInput,
                                onIntervalPresetChange = { preset ->
                                    chainageConfig = chainageConfig.copy(intervalPreset = preset)
                                    convertedResult = null
                                    exportedArtifacts = emptyMap()
                                },
                                onCustomIntervalChange = { raw ->
                                    customIntervalInput = raw
                                    val parsed = raw.trim().toDoubleOrNull()
                                    if (parsed != null && parsed >= 10.0) {
                                        chainageConfig = chainageConfig.copy(customIntervalMetres = parsed)
                                    }
                                    convertedResult = null
                                    exportedArtifacts = emptyMap()
                                },
                                onManualStartChange = { raw ->
                                    manualStartChainageInput = raw
                                    val parsed = GlobalChainageCorrectionEngine.parseFlexibleChainageMetres(raw)
                                    chainageConfig = chainageConfig.copy(manualStartChainageMetres = parsed?.metres)
                                    convertedResult = null
                                    exportedArtifacts = emptyMap()
                                },
                                onDirectionChange = { dir ->
                                    if (dir != clForCh.direction) {
                                        centreline = CentrelineGenerator.reverseCentrelineDirection(clForCh)
                                    }
                                    chainageConfig = chainageConfig.copy(direction = dir)
                                    convertedResult = null
                                    exportedArtifacts = emptyMap()
                                },
                                onQuickConvertSingleCentreline = { executeSingleCentrelineConversion() }
                            )
                        }
                    }

                    // Reference Point Collection + Dedicated Comparison Table
                    val cl = centreline
                    if (cl != null && cl.points.size >= 2) {
                        item {
                            SectionCard(
                                stepNumber = "4",
                                title = "Location Reference Points",
                                subtitle = "Capture GPS, enter Actual Site Chainage, add 2–5 points to validate"
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = { captureCurrentGpsLocation() },
                                        colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.weight(1f).testTag("gcc_get_gps_button")
                                    ) {
                                        Icon(Icons.Default.MyLocation, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(5.dp))
                                        Text("Get Current Location", fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    OutlinedButton(
                                        onClick = { mapPickMode = !mapPickMode },
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.testTag("gcc_pick_on_map_button")
                                    ) {
                                        Icon(Icons.Default.Map, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(if (mapPickMode) "Picking..." else "Pick on Map", fontSize = 12.sp)
                                    }
                                }

                                val match = pendingMatchResult
                                if (match != null && pendingLat != null && pendingLon != null) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Surface(
                                        color = colors.secondarySurface,
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(modifier = Modifier.padding(10.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween
                                            ) {
                                                Text(
                                                    text = "${pendingLocationSource.label} • ${match.matchedCarriageway.label}",
                                                    color = colors.accent,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                                pendingGpsAccuracy?.let { acc ->
                                                    Text(
                                                        text = "GPS ±${String.format(Locale.US, "%.1f", acc)} m",
                                                        color = if (acc > 25f) colors.warning else colors.textSecondary,
                                                        fontSize = 11.sp
                                                    )
                                                }
                                            }
                                            Spacer(modifier = Modifier.height(3.dp))
                                            Text(
                                                text = "Existing KML/KMZ Chainage (Auto): ${Chainage(match.existingFileChainageMetres).format()}",
                                                color = colors.textPrimary,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                            val previewActual = GlobalChainageCorrectionEngine.parseFlexibleChainageMetres(actualChainageInput)
                                            if (previewActual != null) {
                                                val previewOffset = previewActual.metres - match.existingFileChainageMetres
                                                Text(
                                                    text = "Calculated Offset: ${formatSignedMetres(previewOffset)}  (Actual − Existing)",
                                                    color = if (previewOffset >= 0L) colors.success else colors.warning,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            }
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedTextField(
                                        value = actualChainageInput,
                                        onValueChange = { actualChainageInput = it },
                                        label = { Text("Actual Known Site Chainage", fontSize = 11.sp) },
                                        placeholder = { Text("41+000 / 41000 / 41.000", fontSize = 11.sp) },
                                        singleLine = true,
                                        modifier = Modifier.weight(1.3f).testTag("gcc_actual_chainage_input"),
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedBorderColor = colors.accent,
                                            unfocusedBorderColor = colors.subtleSeparator,
                                            focusedTextColor = colors.textPrimary,
                                            unfocusedTextColor = colors.textPrimary
                                        )
                                    )
                                    OutlinedTextField(
                                        value = referenceLabelInput,
                                        onValueChange = { referenceLabelInput = it },
                                        label = { Text("Label", fontSize = 11.sp) },
                                        placeholder = { Text("Point ${references.size + 1}", fontSize = 11.sp) },
                                        singleLine = true,
                                        modifier = Modifier.weight(0.7f),
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedBorderColor = colors.accent,
                                            unfocusedBorderColor = colors.subtleSeparator,
                                            focusedTextColor = colors.textPrimary,
                                            unfocusedTextColor = colors.textPrimary
                                        )
                                    )
                                }

                                Spacer(modifier = Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = { addOrUpdateReferencePoint() },
                                        colors = ButtonDefaults.buttonColors(containerColor = colors.success),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.weight(1f).testTag("gcc_add_reference_button")
                                    ) {
                                        Icon(Icons.Default.AddLocationAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = when {
                                                editingReferenceId != null -> "Update Reference Point"
                                                references.isEmpty() -> "Add Reference Point"
                                                else -> "+ Add Another Correction Point"
                                            },
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    if (editingReferenceId != null) {
                                        TextButton(onClick = {
                                            editingReferenceId = null
                                            actualChainageInput = ""
                                            referenceLabelInput = ""
                                        }) {
                                            Text("Cancel", color = colors.textSecondary, fontSize = 12.sp)
                                        }
                                    }
                                }

                                // Dedicated Reference Comparison Table (Before Global Approval)
                                if (validatedReferences.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(10.dp))
                                    HorizontalDivider(color = colors.subtleSeparator)
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = "Reference Comparison (${validatedReferences.size})",
                                            color = colors.textPrimary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            listOf(5.0, 10.0, 15.0, 25.0).forEach { tol ->
                                                SmallFilterChip(
                                                    label = "±${tol.toInt()}m",
                                                    selected = consistencyToleranceMetres == tol,
                                                    onClick = { consistencyToleranceMetres = tol }
                                                )
                                            }
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))

                                    ReferenceComparisonTable(
                                        references = validatedReferences,
                                        onEdit = { ref ->
                                            editingReferenceId = ref.id
                                            pendingLat = ref.latitude
                                            pendingLon = ref.longitude
                                            pendingGpsAccuracy = ref.gpsAccuracyMetres
                                            pendingLocationSource = ref.locationSource
                                            pendingMatchResult = GlobalChainageCorrectionEngine.matchCoordinateToAlignment(
                                                pkg, cl, GeoPoint(ref.latitude, ref.longitude)
                                            )
                                            actualChainageInput = ref.actualChainage.format()
                                            referenceLabelInput = ref.label
                                        },
                                        onDelete = { ref ->
                                            references = references.filterNot { it.id == ref.id }
                                            convertedResult = null
                                            exportedArtifacts = emptyMap()
                                        }
                                    )

                                    // Comparison Verdict Banner (Case A Consistent vs Case B Outlier Review vs Variable)
                                    locationModel?.let { mdl ->
                                        Spacer(modifier = Modifier.height(8.dp))
                                        val avgAcc = validatedReferences.mapNotNull { it.gpsAccuracyMetres }
                                            .takeIf { it.isNotEmpty() }?.average()
                                        InfoGrid(
                                            items = listOf(
                                                "Offset Spread" to "${mdl.offsetSpreadMetres} m (${formatSignedMetres(mdl.minOffsetMetres)} .. ${formatSignedMetres(mdl.maxOffsetMetres)})",
                                                "Recommended Model" to mdl.modelType.label,
                                                "Avg GPS Accuracy" to (avgAcc?.let { "±${String.format(Locale.US, "%.1f", it)} m" } ?: "Map Selected"),
                                                "Unverified Span" to if (mdl.unverifiedSections.isEmpty()) "None" else "${mdl.unverifiedSections.size} section(s)"
                                            )
                                        )
                                        Spacer(modifier = Modifier.height(6.dp))
                                        when {
                                            mdl.hasConsensusWithOutliers -> {
                                                WarningInlineBox(
                                                    text = mdl.summaryMessage,
                                                    isError = false
                                                )
                                            }
                                            mdl.overallStatus == ReferenceValidationStatus.OFFSET_CONSISTENT -> {
                                                Surface(
                                                    color = colors.success.copy(alpha = 0.14f),
                                                    shape = RoundedCornerShape(8.dp),
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .border(1.dp, colors.success.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(8.dp),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Icon(Icons.Default.Verified, contentDescription = null, tint = colors.success, modifier = Modifier.size(16.dp))
                                                        Spacer(modifier = Modifier.width(6.dp))
                                                        Text(mdl.summaryMessage, color = colors.textPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                                    }
                                                }
                                            }
                                            else -> {
                                                Text(mdl.summaryMessage, color = colors.textSecondary, fontSize = 11.sp)
                                            }
                                        }

                                        if (mdl.modelType == GlobalCorrectionModelType.VARIABLE_GLOBAL_INTERPOLATED || mdl.unverifiedSections.isNotEmpty()) {
                                            Spacer(modifier = Modifier.height(8.dp))
                                            Text("Outside Verified Reference Coverage:", color = colors.textSecondary, fontSize = 11.sp)
                                            Spacer(modifier = Modifier.height(4.dp))
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                ExtrapolationRule.entries.forEach { rule ->
                                                    SmallFilterChip(
                                                        label = if (rule == ExtrapolationRule.HOLD_NEAREST_ENDPOINT) "Hold Endpoint Offset" else "Leave Unverified",
                                                        selected = extrapolationRule == rule,
                                                        onClick = {
                                                            extrapolationRule = rule
                                                            convertedResult = null
                                                        }
                                                    )
                                                }
                                            }
                                        }

                                        mdl.geometryOrOrderErrors.forEach { err ->
                                            Spacer(modifier = Modifier.height(6.dp))
                                            WarningInlineBox(text = err, isError = true)
                                        }
                                        mdl.largeGapWarnings.forEach { gap ->
                                            Spacer(modifier = Modifier.height(6.dp))
                                            WarningInlineBox(text = gap)
                                        }
                                    }
                                }
                            }
                        }

                        // Interactive Alignment Map Preview
                        item {
                            SectionCard(
                                stepNumber = "5",
                                title = "Interactive Alignment Map",
                                subtitle = "Tap alignment to inspect Existing vs Corrected chainage"
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        SmallFilterChip(
                                            label = "Corrected Labels",
                                            selected = showCorrectedLabelsOnMap,
                                            onClick = { showCorrectedLabelsOnMap = true }
                                        )
                                        SmallFilterChip(
                                            label = "Original Labels",
                                            selected = !showCorrectedLabelsOnMap,
                                            onClick = { showCorrectedLabelsOnMap = false }
                                        )
                                    }
                                    if (mapPickMode) {
                                        SmallFilterChip(
                                            label = "Exit Pick",
                                            selected = true,
                                            onClick = { mapPickMode = false }
                                        )
                                    }
                                }

                                GlobalAlignmentMapCanvas(
                                    pkg = pkg,
                                    centreline = cl,
                                    references = validatedReferences,
                                    model = locationModel,
                                    validationRange = validationRangeSummary,
                                    liveGpsPoint = locationState.point,
                                    selectedInspection = selectedInspection,
                                    mapPickMode = mapPickMode,
                                    showCorrectedLabels = showCorrectedLabelsOnMap,
                                    onMapTapped = { tappedGeo ->
                                        if (mapPickMode) {
                                            pendingLat = tappedGeo.latitude
                                            pendingLon = tappedGeo.longitude
                                            pendingGpsAccuracy = null
                                            pendingLocationSource = ReferenceLocationSource.MAP_SELECTION
                                            pendingMatchResult = GlobalChainageCorrectionEngine.matchCoordinateToAlignment(pkg, cl, tappedGeo)
                                            mapPickMode = false
                                            statusBanner = "Map point selected. Enter Actual Site Chainage and add reference." to false
                                        } else {
                                            selectedInspection = GlobalChainageCorrectionEngine.inspectPoint(
                                                pkg = pkg,
                                                centreline = cl,
                                                model = locationModel,
                                                tapPoint = tappedGeo
                                            )
                                        }
                                    }
                                )

                                val insp = selectedInspection
                                if (insp != null) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    InfoGrid(
                                        items = listOf(
                                            "Existing Ch" to insp.existingChainage.format(),
                                            "Corrected Ch" to insp.correctedChainage.format(),
                                            "Offset" to formatSignedMetres(insp.calculatedOffsetMetres),
                                            "Status" to insp.matchStatus
                                        )
                                    )
                                }
                            }
                        }

                        // Final Correction Preview & Apply Card
                        item {
                            SectionCard(
                                stepNumber = "6",
                                title = "Preview & Apply Global Correction",
                                subtitle = "Review before-and-after alignment stations before confirming"
                            ) {
                                if (previewStations.isNotEmpty()) {
                                    StationPreviewTable(stations = previewStations)
                                    Spacer(modifier = Modifier.height(10.dp))
                                } else {
                                    Text(
                                        text = "Add at least 1 location reference point above to preview the global correction.",
                                        color = colors.textMuted,
                                        fontSize = 12.sp
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                }

                                // Optional Compact Range Check Toggle
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Section Check: ${rangeConfig.preset.label}",
                                        color = colors.textSecondary,
                                        fontSize = 11.sp
                                    )
                                    TextButton(onClick = { showAdvancedRange = !showAdvancedRange }) {
                                        Text(
                                            text = if (showAdvancedRange) "Hide Range Options" else "Check Section Range",
                                            color = colors.accent,
                                            fontSize = 11.sp
                                        )
                                    }
                                }

                                if (showAdvancedRange) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        ValidationRangePreset.entries.forEach { preset ->
                                            SmallFilterChip(
                                                label = preset.label,
                                                selected = rangeConfig.preset == preset,
                                                onClick = {
                                                    rangeConfig = rangeConfig.copy(preset = preset)
                                                    showRangeValidationFeedback = null
                                                }
                                            )
                                        }
                                    }
                                    if (rangeConfig.preset == ValidationRangePreset.CUSTOM) {
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            OutlinedTextField(
                                                value = customStartInput,
                                                onValueChange = {
                                                    customStartInput = it
                                                    rangeConfig = rangeConfig.copy(
                                                        customStartExistingMetres = GlobalChainageCorrectionEngine.parseFlexibleChainageMetres(it)?.metres
                                                    )
                                                },
                                                label = { Text("Start Ch", fontSize = 11.sp) },
                                                singleLine = true,
                                                modifier = Modifier.weight(1f)
                                            )
                                            OutlinedTextField(
                                                value = customEndInput,
                                                onValueChange = {
                                                    customEndInput = it
                                                    rangeConfig = rangeConfig.copy(
                                                        customEndExistingMetres = GlobalChainageCorrectionEngine.parseFlexibleChainageMetres(it)?.metres
                                                    )
                                                },
                                                label = { Text("End Ch", fontSize = 11.sp) },
                                                singleLine = true,
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }
                                    validationRangeSummary?.let { summary ->
                                        Spacer(modifier = Modifier.height(6.dp))
                                        InfoGrid(
                                            items = listOf(
                                                "Section" to "${summary.existingStartChainage.format()} → ${summary.existingEndChainage.format()}",
                                                "Corrected" to "${summary.correctedStartChainage.format()} → ${summary.correctedEndChainage.format()}",
                                                "GPS Status" to summary.gpsMatchStatusLabel,
                                                "Coverage" to formatLengthKmReadable(summary.coverageLengthMetres)
                                            )
                                        )
                                    }
                                    if (showRangeValidationFeedback != null) {
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Text(showRangeValidationFeedback!!, color = colors.accent, fontSize = 11.sp)
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (convertedResult != null) {
                                        OutlinedButton(
                                            onClick = {
                                                convertedResult = null
                                                exportedArtifacts = emptyMap()
                                                statusBanner = "Correction undone. Adjust references or re-apply." to false
                                            },
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.testTag("gcc_undo_correction_button")
                                        ) {
                                            Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = null, modifier = Modifier.size(15.dp))
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Undo", fontSize = 12.sp)
                                        }
                                    } else {
                                        OutlinedButton(
                                            onClick = {
                                                val s = validationRangeSummary
                                                showAdvancedRange = true
                                                showRangeValidationFeedback = if (s == null) {
                                                    "No alignment range available."
                                                } else if (s.isValidated) {
                                                    "Validated ${s.preset.label}: ${s.correctedStartChainage.format()} → ${s.correctedEndChainage.format()} (${s.gpsMatchStatusLabel})."
                                                } else {
                                                    "Needs review: ${s.gpsMatchStatusLabel}."
                                                }
                                            },
                                            enabled = validationRangeSummary != null,
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.testTag("gcc_validate_range_button")
                                        ) {
                                            Text("Validate Range", fontSize = 12.sp, maxLines = 1)
                                        }
                                    }
                                    Button(
                                        onClick = { showApplyConfirmDialog = true },
                                        enabled = locationModel != null,
                                        colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.weight(1f).testTag("gcc_correct_entire_button")
                                    ) {
                                        Icon(Icons.Default.Verified, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(5.dp))
                                        Text("Correct Entire Alignment", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }

                // =============================================================
                // APPLIED SUMMARY + 3 FINAL EXPORTS (Shared by Manual & Location)
                // =============================================================
                val converted = convertedResult
                if (pkg != null && primaryMode == ConverterPrimaryMode.CHAINAGE_CORRECTION && converted != null) {
                    item {
                        SectionCard(
                            stepNumber = "✓",
                            title = "Before & After Summary",
                            subtitle = "Original geographic coordinates and geometry preserved untouched"
                        ) {
                            ComparisonTable(rows = converted.comparisonRows)
                            converted.validationNotes.forEach { note ->
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = "• $note",
                                    color = if (converted.chainageProgressionValid) colors.textSecondary else colors.warning,
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }

                    item {
                        SectionCard(
                            stepNumber = "↓",
                            title = "Export Single Centreline & Save to Storage",
                            subtitle = "Validated for Google Earth & CTECS • Choose Save to Storage for device folder picker"
                        ) {
                            val latestReport = exportedArtifacts.values.mapNotNull { it.validationReport }.lastOrNull()
                            if (latestReport != null) {
                                ExportValidationChecklistCard(report = latestReport)
                                Spacer(modifier = Modifier.height(10.dp))
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                ExportActionRow(
                                    format = GlobalExportFormat.STANDARD_KML,
                                    suggestedName = GlobalKmlKmzExporter.buildSingleCentrelineFileName(converted.baseOutputName, GlobalExportFormat.STANDARD_KML),
                                    artifact = exportedArtifacts[GlobalExportFormat.STANDARD_KML],
                                    enabled = !isBusy,
                                    testTag = "gcc_export_kml_button",
                                    saveTestTag = "gcc_save_storage_kml_button",
                                    onExport = { exportConvertedFile(GlobalExportFormat.STANDARD_KML) },
                                    onSaveToStorage = { launchSaveToStorage(GlobalExportFormat.STANDARD_KML) },
                                    onShare = { art -> shareExportedFile(art.filePath, art.fileName, art.savedContentUri) },
                                    onReopen = { art -> reopenExportedFile(art) }
                                )
                                ExportActionRow(
                                    format = GlobalExportFormat.STANDARD_KMZ,
                                    suggestedName = GlobalKmlKmzExporter.buildSingleCentrelineFileName(converted.baseOutputName, GlobalExportFormat.STANDARD_KMZ),
                                    artifact = exportedArtifacts[GlobalExportFormat.STANDARD_KMZ],
                                    enabled = !isBusy,
                                    testTag = "gcc_export_kmz_button",
                                    saveTestTag = "gcc_save_storage_kmz_button",
                                    onExport = { exportConvertedFile(GlobalExportFormat.STANDARD_KMZ) },
                                    onSaveToStorage = { launchSaveToStorage(GlobalExportFormat.STANDARD_KMZ) },
                                    onShare = { art -> shareExportedFile(art.filePath, art.fileName, art.savedContentUri) },
                                    onReopen = { art -> reopenExportedFile(art) }
                                )
                                ExportActionRow(
                                    format = GlobalExportFormat.CTECS_COMPATIBLE_KMZ,
                                    suggestedName = GlobalKmlKmzExporter.buildSingleCentrelineFileName(converted.baseOutputName, GlobalExportFormat.CTECS_COMPATIBLE_KMZ),
                                    artifact = exportedArtifacts[GlobalExportFormat.CTECS_COMPATIBLE_KMZ],
                                    enabled = !isBusy,
                                    highlight = true,
                                    testTag = "gcc_export_ctecs_kmz_button",
                                    saveTestTag = "gcc_save_storage_ctecs_button",
                                    onExport = { exportConvertedFile(GlobalExportFormat.CTECS_COMPATIBLE_KMZ) },
                                    onSaveToStorage = { launchSaveToStorage(GlobalExportFormat.CTECS_COMPATIBLE_KMZ) },
                                    onShare = { art -> shareExportedFile(art.filePath, art.fileName, art.savedContentUri) },
                                    onReopen = { art -> reopenExportedFile(art) }
                                )
                            }

                            if (onImportIntoActiveProject != null) {
                                Spacer(modifier = Modifier.height(10.dp))
                                HorizontalDivider(color = colors.subtleSeparator)
                                Spacer(modifier = Modifier.height(8.dp))
                                OutlinedButton(
                                    onClick = {
                                        projectImportDirectMode = false
                                        showProjectImportDialog = true
                                    },
                                    enabled = activeProject != null && !isBusy,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth().testTag("gcc_import_into_project_button")
                                ) {
                                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = if (activeProject != null) {
                                            "Import into Active Project (${activeProject.name})"
                                        } else {
                                            "Select Active Project in Project Management to Import"
                                        },
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                item { Spacer(modifier = Modifier.height(24.dp)) }
            }
        }
    }

    // Manual Centreline Geometry Picker Dialog
    if (showGeometryPickerDialog && importedPackage != null) {
        val candidates = importedPackage!!.geometries.filter { it.linePaths.isNotEmpty() || it.polygonRings.isNotEmpty() }
        AlertDialog(
            onDismissRequest = { showGeometryPickerDialog = false },
            containerColor = colors.surface,
            title = { Text("Select Centreline Geometry", color = colors.textPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp) },
            text = {
                if (candidates.isEmpty()) {
                    Text("No line or polygon geometries found in this file.", color = colors.textSecondary, fontSize = 13.sp)
                } else {
                    LazyColumn(modifier = Modifier.height(260.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(candidates) { geom ->
                            Surface(
                                color = colors.secondarySurface,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        centreline = CentrelineGenerator.useGeometryAsCentreline(importedPackage!!, geom)
                                        convertedResult = null
                                        showGeometryPickerDialog = false
                                    }
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text(geom.name, color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "${geom.carriagewayClass.label} • ${formatLengthKmReadable(geom.lengthMetres)}",
                                        color = colors.textMuted,
                                        fontSize = 11.sp
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showGeometryPickerDialog = false }) {
                    Text("Close", color = colors.accent)
                }
            }
        )
    }

    // Confirmation Dialog before Applying Global Correction (Method A or Method B)
    if (showApplyConfirmDialog && importedPackage != null && centreline != null && activeModel != null) {
        val pkg = importedPackage!!
        val cl = centreline!!
        val mdl = activeModel
        val previewStart = Chainage(
            GlobalChainageCorrectionEngine.existingChainageAtDistance(pkg, cl, 0.0) +
                GlobalChainageCorrectionEngine.computeOffsetAtDistance(mdl, 0.0).first
        )
        val previewEnd = Chainage(
            GlobalChainageCorrectionEngine.existingChainageAtDistance(pkg, cl, cl.totalLengthMetres) +
                GlobalChainageCorrectionEngine.computeOffsetAtDistance(mdl, cl.totalLengthMetres).first
        )
        AlertDialog(
            onDismissRequest = { showApplyConfirmDialog = false },
            containerColor = colors.surface,
            title = { Text("Confirm Global Chainage Correction", color = colors.textPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = if (mdl.isManualGlobalModel) "Method: Manual Global Correction" else "Model: ${mdl.modelType.label}",
                        color = colors.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(mdl.summaryMessage, color = colors.textSecondary, fontSize = 12.sp)
                    HorizontalDivider(color = colors.subtleSeparator)
                    Text(
                        "Range: ${pkg.existingStartChainage?.format() ?: "0+000"}–${pkg.existingEndChainage?.format() ?: "N/A"} → ${previewStart.format()}–${previewEnd.format()}",
                        color = colors.accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (mdl.hasConsensusWithOutliers) {
                        Text(
                            "Warning: One or more reference points are marked for Review. You may cancel to edit/delete them first.",
                            color = colors.warning,
                            fontSize = 11.sp
                        )
                    }
                    Text(
                        "Original file & geographic coordinates will remain untouched.",
                        color = colors.textMuted,
                        fontSize = 11.sp
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showApplyConfirmDialog = false
                        executeApplyGlobalCorrection()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
                    modifier = Modifier.testTag("gcc_confirm_apply_button")
                ) {
                    Text("Approve & Apply")
                }
            },
            dismissButton = {
                TextButton(onClick = { showApplyConfirmDialog = false }) {
                    Text("Cancel", color = colors.textSecondary)
                }
            }
        )
    }

    // Optional Project Import Confirmation Dialog (Direct or Corrected)
    if (showProjectImportDialog && activeProject != null && importedPackage != null) {
        val pkg = importedPackage!!
        val converted = convertedResult
        val targetFileName = if (projectImportDirectMode) {
            GlobalKmlKmzExporter.buildDirectExportFileName(pkg.baseName, ctecsOptimized = true)
        } else {
            converted?.let { GlobalKmlKmzExporter.buildExportFileName(it.baseOutputName, GlobalExportFormat.CTECS_COMPATIBLE_KMZ) }
                ?: "${pkg.baseName}_Chainage_Corrected_CTECS.kmz"
        }
        AlertDialog(
            onDismissRequest = { showProjectImportDialog = false },
            containerColor = colors.surface,
            title = { Text("Import KMZ into Active Project?", color = colors.textPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Project: ${activeProject.name}", color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text("File: $targetFileName", color = colors.textSecondary, fontSize = 12.sp)
                    WarningInlineBox(
                        text = "Existing local chainage calibrations remain separate. Review calibrations after importing."
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showProjectImportDialog = false
                        isBusy = true
                        scope.launch {
                            val exportRes = withContext(Dispatchers.IO) {
                                if (projectImportDirectMode) {
                                    val existing = directCtecsArtifact
                                    if (existing != null && File(existing.filePath).exists()) {
                                        Result.success(existing)
                                    } else {
                                        GlobalKmlKmzExporter.exportDirectKmzToDirectory(
                                            pkg = pkg,
                                            centreline = centreline,
                                            ctecsOptimized = true,
                                            outputDirectory = historyRepo.exportsDirectory
                                        )
                                    }
                                } else if (converted != null) {
                                    val existing = exportedArtifacts[GlobalExportFormat.CTECS_COMPATIBLE_KMZ]
                                    if (existing != null && File(existing.filePath).exists()) {
                                        Result.success(existing)
                                    } else {
                                        GlobalKmlKmzExporter.exportToDirectory(
                                            pkg = pkg,
                                            converted = converted,
                                            format = GlobalExportFormat.CTECS_COMPATIBLE_KMZ,
                                            outputDirectory = historyRepo.exportsDirectory
                                        )
                                    }
                                } else {
                                    Result.failure(IllegalStateException("No converted alignment ready."))
                                }
                            }
                            if (exportRes.isSuccess) {
                                val art = exportRes.getOrThrow()
                                if (projectImportDirectMode) {
                                    directCtecsArtifact = art
                                } else {
                                    exportedArtifacts = exportedArtifacts + (GlobalExportFormat.CTECS_COMPATIBLE_KMZ to art)
                                    converted?.let {
                                        historyRecords = withContext(Dispatchers.IO) {
                                            historyRepo.recordExportArtifact(it.id, art)
                                        }
                                    }
                                }
                                onImportIntoActiveProject?.invoke(File(art.filePath), art.fileName) { ok, msg ->
                                    isBusy = false
                                    statusBanner = msg to !ok
                                }
                            } else {
                                isBusy = false
                                statusBanner = "Could not prepare KMZ: ${exportRes.exceptionOrNull()?.message}" to true
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.accent)
                ) {
                    Text("Confirm Import")
                }
            },
            dismissButton = {
                TextButton(onClick = { showProjectImportDialog = false }) {
                    Text("Cancel", color = colors.textSecondary)
                }
            }
        )
    }
}

@Composable
private fun ModeOptionCard(
    title: String,
    subtitle: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val colors = CtecsTheme.colors
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) colors.accent.copy(alpha = 0.14f) else colors.secondarySurface)
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) colors.accent else colors.subtleSeparator,
                shape = RoundedCornerShape(10.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp)
    ) {
        Text(
            text = title,
            color = if (selected) colors.accent else colors.textPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = subtitle,
            color = colors.textMuted,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun MethodSegmentButton(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val colors = CtecsTheme.colors
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) colors.accent else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) colors.onAccent else colors.textSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
private fun ReferenceComparisonTable(
    references: List<CorrectionReferencePoint>,
    onEdit: (CorrectionReferencePoint) -> Unit,
    onDelete: (CorrectionReferencePoint) -> Unit
) {
    val colors = CtecsTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .border(1.dp, colors.subtleSeparator, RoundedCornerShape(10.dp))
            .testTag("gcc_reference_comparison_table")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.secondarySurface)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Ref", color = colors.textMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(0.75f))
            Text("Existing", color = colors.textMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(0.9f))
            Text("Actual", color = colors.textMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(0.9f))
            Text("Offset", color = colors.accent, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(0.95f))
            Text("Status", color = colors.textMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(0.85f))
            Spacer(modifier = Modifier.width(52.dp))
        }
        references.forEachIndexed { idx, ref ->
            if (idx > 0) HorizontalDivider(color = colors.subtleSeparator)
            val isReview = ref.isConsensusOutlier ||
                ref.status == ReferenceValidationStatus.REVIEW_REQUIRED ||
                ref.status == ReferenceValidationStatus.LOW_GPS_ACCURACY ||
                ref.status == ReferenceValidationStatus.INVALID_REFERENCE
            val rowBg = if (isReview) colors.warning.copy(alpha = 0.08f) else Color.Transparent
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(rowBg)
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = ref.label,
                        color = colors.textPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(0.75f)
                    )
                    Text(
                        text = ref.existingChainage.format(),
                        color = colors.textSecondary,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        modifier = Modifier.weight(0.9f)
                    )
                    Text(
                        text = ref.actualChainage.format(),
                        color = colors.textPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        modifier = Modifier.weight(0.9f)
                    )
                    Text(
                        text = ref.formattedOffset,
                        color = if (isReview) colors.warning else colors.success,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        modifier = Modifier.weight(0.95f)
                    )
                    Box(modifier = Modifier.weight(0.85f)) {
                        CompactStatusPill(ref.status, ref.isConsensusOutlier)
                    }
                    Row(modifier = Modifier.width(52.dp), horizontalArrangement = Arrangement.End) {
                        IconButton(onClick = { onEdit(ref) }, modifier = Modifier.size(26.dp)) {
                            Icon(Icons.Default.Edit, contentDescription = "Edit ${ref.label}", tint = colors.textSecondary, modifier = Modifier.size(14.dp))
                        }
                        IconButton(onClick = { onDelete(ref) }, modifier = Modifier.size(26.dp)) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete ${ref.label}", tint = colors.error, modifier = Modifier.size(14.dp))
                        }
                    }
                }
                if (isReview && ref.validationMessages.isNotEmpty()) {
                    Text(
                        text = ref.validationMessages.last(),
                        color = colors.warning,
                        fontSize = 10.sp,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactStatusPill(status: ReferenceValidationStatus, isOutlier: Boolean) {
    val colors = CtecsTheme.colors
    val (label, tint) = when {
        isOutlier || status == ReferenceValidationStatus.REVIEW_REQUIRED -> "Review" to colors.warning
        status == ReferenceValidationStatus.VERIFIED || status == ReferenceValidationStatus.OFFSET_CONSISTENT -> "Verified" to colors.success
        status == ReferenceValidationStatus.OFFSET_VARIATION_DETECTED -> "Variable" to colors.accent
        status == ReferenceValidationStatus.LOW_GPS_ACCURACY -> "Low GPS" to colors.warning
        status == ReferenceValidationStatus.INVALID_REFERENCE -> "Invalid" to colors.error
        else -> "Pending" to colors.textMuted
    }
    Surface(
        color = tint.copy(alpha = 0.16f),
        shape = RoundedCornerShape(5.dp)
    ) {
        Text(
            text = label,
            color = tint,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun StationPreviewTable(stations: List<AlignmentPreviewStation>) {
    val colors = CtecsTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .border(1.dp, colors.subtleSeparator, RoundedCornerShape(10.dp))
            .testTag("gcc_preview_station_table")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.secondarySurface)
                .padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            Text("Existing Chainage", color = colors.textMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text("Corrected Chainage", color = colors.accent, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text("Offset", color = colors.textMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(0.8f))
        }
        stations.forEachIndexed { idx, row ->
            if (idx > 0) HorizontalDivider(color = colors.subtleSeparator)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = row.existingChainage.format(),
                    color = colors.textPrimary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = row.correctedChainage.format(),
                    color = colors.success,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = formatSignedMetres(row.offsetMetres),
                    color = colors.textSecondary,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.weight(0.8f)
                )
            }
        }
    }
}

@Composable
private fun TabPill(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val colors = CtecsTheme.colors
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) colors.accent else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (selected) colors.onAccent else colors.textSecondary,
            modifier = Modifier.size(15.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = label,
            color = if (selected) colors.onAccent else colors.textSecondary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
private fun SectionCard(
    stepNumber: String,
    title: String,
    subtitle: String,
    content: @Composable () -> Unit
) {
    val colors = CtecsTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surface)
            .border(1.dp, colors.subtleSeparator, RoundedCornerShape(14.dp))
            .padding(12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(colors.accent.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stepNumber,
                    color = colors.accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = colors.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = subtitle,
                    color = colors.textMuted,
                    fontSize = 11.sp
                )
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        content()
    }
}

@Composable
private fun InfoGrid(items: List<Pair<String, String>>) {
    val colors = CtecsTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        items.chunked(2).forEach { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                pair.forEach { (k, v) ->
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.secondarySurface)
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        Text(k, color = colors.textMuted, fontSize = 10.sp)
                        Text(
                            text = v,
                            color = colors.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun WarningInlineBox(text: String, isError: Boolean = false) {
    val colors = CtecsTheme.colors
    val tint = if (isError) colors.error else colors.warning
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(tint.copy(alpha = 0.12f))
            .border(1.dp, tint.copy(alpha = 0.3f), RoundedCornerShape(8.dp))
            .padding(8.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            imageVector = if (isError) Icons.Default.Warning else Icons.Default.Info,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(15.dp).padding(top = 1.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(text = text, color = colors.textPrimary, fontSize = 11.sp)
    }
}

@Composable
private fun SmallFilterChip(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val colors = CtecsTheme.colors
    Surface(
        color = if (selected) colors.accent else colors.secondarySurface,
        shape = RoundedCornerShape(8.dp),
        modifier = modifier
            .border(
                width = 1.dp,
                color = if (selected) colors.accent else colors.subtleSeparator,
                shape = RoundedCornerShape(8.dp)
            )
            .clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            color = if (selected) colors.onAccent else colors.textPrimary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun ChainageGenerationCard(
    config: ChainageGenerationConfig,
    centrelineDirection: AlignmentDirection,
    customIntervalInput: String,
    manualStartInput: String,
    onIntervalPresetChange: (ChainageIntervalPreset) -> Unit,
    onCustomIntervalChange: (String) -> Unit,
    onManualStartChange: (String) -> Unit,
    onDirectionChange: (AlignmentDirection) -> Unit,
    onQuickConvertSingleCentreline: () -> Unit
) {
    val colors = CtecsTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surface)
            .border(1.dp, colors.subtleSeparator, RoundedCornerShape(14.dp))
            .padding(12.dp)
            .testTag("gcc_chainage_config_card")
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(colors.accent.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                Text("+", color = colors.accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(modifier = Modifier.width(8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Chainage Interval & Single Centreline",
                    color = colors.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Preserve source chainages or generate clean stations along the centreline",
                    color = colors.textMuted,
                    fontSize = 11.sp
                )
            }
        }
        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val presetTags = mapOf(
                ChainageIntervalPreset.PRESERVE_EXISTING to "gcc_interval_existing",
                ChainageIntervalPreset.INTERVAL_100M to "gcc_interval_100m",
                ChainageIntervalPreset.INTERVAL_250M to "gcc_interval_250m",
                ChainageIntervalPreset.INTERVAL_500M to "gcc_interval_500m",
                ChainageIntervalPreset.INTERVAL_1000M to "gcc_interval_1000m",
                ChainageIntervalPreset.CUSTOM to "gcc_interval_custom"
            )
            ChainageIntervalPreset.entries.forEach { preset ->
                SmallFilterChip(
                    label = preset.label,
                    selected = config.intervalPreset == preset,
                    modifier = Modifier.testTag(presetTags[preset] ?: ""),
                    onClick = { onIntervalPresetChange(preset) }
                )
            }
        }

        if (config.intervalPreset == ChainageIntervalPreset.CUSTOM) {
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = customIntervalInput,
                onValueChange = onCustomIntervalChange,
                label = { Text("Custom Interval (metres)", fontSize = 11.sp) },
                placeholder = { Text("200", fontSize = 12.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("gcc_custom_interval_input"),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = colors.accent,
                    unfocusedBorderColor = colors.subtleSeparator,
                    focusedTextColor = colors.textPrimary,
                    unfocusedTextColor = colors.textPrimary
                )
            )
        }

        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = manualStartInput,
                onValueChange = onManualStartChange,
                label = { Text("Start Chainage (Optional)", fontSize = 11.sp) },
                placeholder = { Text("0+000 / 28+000", fontSize = 11.sp) },
                singleLine = true,
                modifier = Modifier.weight(1.1f).testTag("gcc_manual_start_chainage_input"),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = colors.accent,
                    unfocusedBorderColor = colors.subtleSeparator,
                    focusedTextColor = colors.textPrimary,
                    unfocusedTextColor = colors.textPrimary
                )
            )
            Column(
                modifier = Modifier.weight(0.9f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                SmallFilterChip(
                    label = "Increasing",
                    selected = centrelineDirection != AlignmentDirection.DECREASING,
                    modifier = Modifier.fillMaxWidth().testTag("gcc_direction_increasing"),
                    onClick = { onDirectionChange(AlignmentDirection.INCREASING) }
                )
                SmallFilterChip(
                    label = "Decreasing",
                    selected = centrelineDirection == AlignmentDirection.DECREASING,
                    modifier = Modifier.fillMaxWidth().testTag("gcc_direction_decreasing"),
                    onClick = { onDirectionChange(AlignmentDirection.DECREASING) }
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        OutlinedButton(
            onClick = onQuickConvertSingleCentreline,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth().testTag("gcc_convert_single_centreline_button")
        ) {
            Icon(Icons.Default.Route, contentDescription = null, tint = colors.accent, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "Convert Single Centreline (No Offset)",
                color = colors.accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Composable
private fun ExportValidationChecklistCard(report: ExportValidationReport) {
    val colors = CtecsTheme.colors
    val tint = if (report.isValid) colors.success else colors.warning
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(tint.copy(alpha = 0.10f))
            .border(1.dp, tint.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
            .padding(10.dp)
            .testTag("gcc_export_validation_card")
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = if (report.isValid) Icons.Default.Verified else Icons.Default.Warning,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = if (report.isValid) {
                    "Export Validation Passed (${report.checks.size}/${report.checks.size})"
                } else {
                    "Export Validation Review Required"
                },
                color = colors.textPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        report.checks.forEach { check ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = if (check.passed) Icons.Default.CheckCircle else Icons.Default.Warning,
                    contentDescription = null,
                    tint = if (check.passed) colors.success else colors.error,
                    modifier = Modifier.size(13.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "${check.name}: ${check.detail}",
                    color = colors.textSecondary,
                    fontSize = 10.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ComparisonTable(rows: List<com.example.globalchainage.ChainageComparisonRow>) {
    val colors = CtecsTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .border(1.dp, colors.subtleSeparator, RoundedCornerShape(10.dp))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.secondarySurface)
                .padding(horizontal = 10.dp, vertical = 7.dp)
        ) {
            Text("Item", color = colors.textMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(0.9f))
            Text("Existing File", color = colors.textMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text("Corrected File", color = colors.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1.1f))
        }
        rows.forEachIndexed { idx, row ->
            if (idx > 0) HorizontalDivider(color = colors.subtleSeparator)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 7.dp)
            ) {
                Text(row.label, color = colors.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(0.9f))
                Text(row.existingValue, color = colors.textPrimary, fontSize = 11.sp, modifier = Modifier.weight(1f))
                Text(
                    row.correctedValue,
                    color = if (row.highlight) colors.success else colors.textPrimary,
                    fontSize = 11.sp,
                    fontWeight = if (row.highlight) FontWeight.Bold else FontWeight.Medium,
                    modifier = Modifier.weight(1.1f)
                )
            }
        }
    }
}

@Composable
private fun ExportActionRow(
    format: GlobalExportFormat,
    suggestedName: String,
    artifact: ExportedAlignmentArtifact?,
    enabled: Boolean,
    highlight: Boolean = false,
    titleOverride: String? = null,
    testTag: String,
    saveTestTag: String? = null,
    onExport: () -> Unit,
    onSaveToStorage: (() -> Unit)? = null,
    onShare: (ExportedAlignmentArtifact) -> Unit,
    onReopen: ((ExportedAlignmentArtifact) -> Unit)? = null
) {
    val colors = CtecsTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (highlight) colors.accent.copy(alpha = 0.09f) else colors.secondarySurface)
            .border(
                1.dp,
                if (highlight) colors.accent.copy(alpha = 0.35f) else colors.subtleSeparator,
                RoundedCornerShape(10.dp)
            )
            .padding(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(titleOverride ?: format.label, color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text(
                    artifact?.fileName ?: suggestedName,
                    color = colors.textMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = onExport,
                    enabled = enabled,
                    colors = ButtonDefaults.buttonColors(containerColor = if (highlight) colors.accent else colors.elevatedSurface),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.testTag(testTag)
                ) {
                    Text(
                        text = if (artifact != null) "Re-Export" else "Export",
                        color = if (highlight) colors.onAccent else colors.textPrimary,
                        fontSize = 11.sp
                    )
                }
                if (onSaveToStorage != null) {
                    OutlinedButton(
                        onClick = onSaveToStorage,
                        enabled = enabled,
                        shape = RoundedCornerShape(8.dp),
                        modifier = if (saveTestTag != null) Modifier.testTag(saveTestTag) else Modifier
                    ) {
                        Icon(Icons.Default.SaveAlt, contentDescription = "Save to Storage", tint = colors.accent, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Save", color = colors.accent, fontSize = 11.sp)
                    }
                }
            }
        }
        if (artifact != null) {
            Spacer(modifier = Modifier.height(6.dp))
            val extLabel = format.extension.uppercase(Locale.US)
            val locLabel = artifact.savedLocationDisplay ?: "App Exports"
            Text(
                text = "$extLabel • ${formatFileSizeReadable(artifact.fileSizeBytes)} • Location: $locLabel",
                color = colors.textPrimary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = artifact.validationSummary,
                color = if (artifact.ctecsParserValidated) colors.success else colors.warning,
                fontSize = 10.sp
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SmallFilterChip(
                    label = "Share",
                    selected = false,
                    onClick = { onShare(artifact) }
                )
                if (onReopen != null) {
                    SmallFilterChip(
                        label = "Reopen",
                        selected = false,
                        onClick = { onReopen(artifact) }
                    )
                }
            }
        }
    }
}

@Composable
private fun HistoryListContent(
    records: List<ConversionHistoryRecord>,
    onShareFile: (String, String) -> Unit,
    onDeleteRecord: (String) -> Unit
) {
    val colors = CtecsTheme.colors
    val dateFmt = remember { SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.US) }

    if (records.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Default.History, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(36.dp))
                Spacer(modifier = Modifier.height(8.dp))
                Text("No Conversions Yet", color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "Converted KML/KMZ files and calibration summaries appear here separately from Local Chainage Calibration.",
                    color = colors.textMuted,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item { Spacer(modifier = Modifier.height(2.dp)) }
        items(records, key = { it.id }) { rec ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.surface)
                    .border(1.dp, colors.subtleSeparator, RoundedCornerShape(12.dp))
                    .padding(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(rec.originalFileName, color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(dateFmt.format(Date(rec.createdAtMs)), color = colors.textMuted, fontSize = 10.sp)
                    }
                    IconButton(onClick = { onDeleteRecord(rec.id) }, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete history", tint = colors.error, modifier = Modifier.size(16.dp))
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                InfoGrid(
                    items = listOf(
                        "Existing Range" to rec.existingRangeLabel,
                        "Corrected Range" to rec.correctedRangeLabel,
                        "Method / Model" to "${rec.modelTypeLabel} (${rec.offsetSummary})",
                        "Status" to "${rec.validationStatus} • ${rec.referenceCount} pts"
                    )
                )
                if (rec.referenceSummaries.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    rec.referenceSummaries.forEach { line ->
                        Text("• $line", color = colors.textSecondary, fontSize = 11.sp)
                    }
                }
                if (rec.exportedFilePaths.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        rec.exportedFilePaths.forEach { (fmtLabel, path) ->
                            val fileName = File(path).name
                            SmallFilterChip(
                                label = "Share $fmtLabel",
                                selected = false,
                                onClick = { onShareFile(path, fileName) }
                            )
                        }
                    }
                }
            }
        }
        item { Spacer(modifier = Modifier.height(20.dp)) }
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
        else -> "Selected Device Folder"
    }
}
