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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Route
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.example.globalchainage.AlignmentSampleInspection
import com.example.globalchainage.CentrelineGenerator
import com.example.globalchainage.CentrelineResult
import com.example.globalchainage.ConversionHistoryRecord
import com.example.globalchainage.ConvertedAlignmentResult
import com.example.globalchainage.CorrectionReferencePoint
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
 * Completely isolated from existing KMZ/KML Management and Local Chainage Calibration workflows.
 * Uses AMOLED True Black dark theme & clean Light theme via [CtecsTheme.colors].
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
    var centreline by remember { mutableStateOf<CentrelineResult?>(null) }
    var references by remember { mutableStateOf<List<CorrectionReferencePoint>>(emptyList()) }
    var consistencyToleranceMetres by remember { mutableDoubleStateOf(GlobalChainageCorrectionEngine.DEFAULT_CONSISTENCY_TOLERANCE_METRES) }
    var extrapolationRule by remember { mutableStateOf(ExtrapolationRule.HOLD_NEAREST_ENDPOINT) }
    var rangeConfig by remember { mutableStateOf(ValidationRangeConfig(preset = ValidationRangePreset.ENTIRE_ALIGNMENT)) }
    var customStartInput by remember { mutableStateOf("") }
    var customEndInput by remember { mutableStateOf("") }
    var manualOffsetOverrideInput by remember { mutableStateOf("") }

    // Reference input state (GPS or Map selected)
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

    // Conversion, confirmation, export, history & status state
    var convertedResult by remember { mutableStateOf<ConvertedAlignmentResult?>(null) }
    var exportedArtifacts by remember { mutableStateOf<Map<GlobalExportFormat, ExportedAlignmentArtifact>>(emptyMap()) }
    var historyRecords by remember { mutableStateOf<List<ConversionHistoryRecord>>(emptyList()) }
    var statusBanner by remember { mutableStateOf<Pair<String, Boolean>?>(null) } // message, isError
    var isBusy by remember { mutableStateOf(false) }
    var loadProgressFileName by remember { mutableStateOf<String?>(null) }
    var loadProgressStage by remember { mutableStateOf<String?>(null) }
    var loadProgressPercent by remember { mutableIntStateOf(0) }
    var activeLoadJob by remember { mutableStateOf<Job?>(null) }
    val loadCancelled = remember { AtomicBoolean(false) }

    var showGeometryPickerDialog by remember { mutableStateOf(false) }
    var showApplyConfirmDialog by remember { mutableStateOf(false) }
    var showProjectImportDialog by remember { mutableStateOf(false) }
    var showRangeValidationFeedback by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        historyRecords = withContext(Dispatchers.IO) { historyRepo.loadHistory() }
    }

    // Derived validated references, global model & range summary
    val validatedReferences = remember(references, consistencyToleranceMetres) {
        GlobalChainageCorrectionEngine.validateReferences(references, consistencyToleranceMetres)
    }

    val manualOverrideMetres = remember(manualOffsetOverrideInput) {
        manualOffsetOverrideInput.trim().takeIf { it.isNotEmpty() }?.toLongOrNull()
    }

    val currentModel: GlobalCorrectionModel? = remember(
        importedPackage,
        centreline,
        validatedReferences,
        consistencyToleranceMetres,
        extrapolationRule,
        manualOverrideMetres
    ) {
        val pkg = importedPackage
        val cl = centreline
        if (pkg != null && cl != null && validatedReferences.isNotEmpty()) {
            GlobalChainageCorrectionEngine.buildGlobalModel(
                pkg = pkg,
                centreline = cl,
                references = validatedReferences,
                consistencyToleranceMetres = consistencyToleranceMetres,
                extrapolationRule = extrapolationRule,
                manualOffsetOverrideMetres = manualOverrideMetres
            )
        } else null
    }

    val validationRangeSummary: ValidationRangeSummary? = remember(
        importedPackage,
        centreline,
        validatedReferences,
        currentModel,
        rangeConfig
    ) {
        val pkg = importedPackage
        val cl = centreline
        if (pkg != null && cl != null && cl.points.size >= 2) {
            GlobalChainageCorrectionEngine.evaluateValidationRange(
                pkg = pkg,
                centreline = cl,
                references = validatedReferences,
                model = currentModel,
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
                pendingLat = null
                pendingLon = null
                pendingMatchResult = null
                selectedInspection = null
                showRangeValidationFeedback = null
                statusBanner = if (isRedirectedFromImport) {
                    "Loaded '${loadedPkg.fileName}' into KMZ/KML Converter. Generate centreline and review before converting." to false
                } else {
                    "Imported '${loadedPkg.fileName}' successfully. Generate centreline to begin." to false
                }
            } else {
                if (deleteFileAfterLoadFailureOrCancel) runCatching { file.delete() }
                statusBanner = (result.exceptionOrNull()?.message ?: "Failed to import KML/KMZ file.") to true
            }
        }
    }

    // Automatically pre-load a redirected large/complex file handed off from normal CTECS import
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

    // File picker for Android device storage (KML / KMZ) — streams to temp file without readBytes() OOM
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
                                if (loadCancelled.get()) {
                                    throw CancellationException("Import cancelled.")
                                }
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

    fun captureCurrentGpsLocation() {
        val pkg = importedPackage
        val cl = centreline
        if (pkg == null || cl == null || cl.points.size < 2) {
            statusBanner = "Generate and approve the centreline before capturing GPS." to true
            return
        }
        val pt = locationState.point
        if (pt == null) {
            statusBanner = "Waiting for live GPS fix. Ensure Location is enabled or use 'Pick on Map'." to true
            return
        }
        pendingLat = pt.latitude
        pendingLon = pt.longitude
        pendingGpsAccuracy = locationState.accuracy
        pendingLocationSource = ReferenceLocationSource.LIVE_GPS
        pendingMatchResult = GlobalChainageCorrectionEngine.matchCoordinateToAlignment(pkg, cl, pt)
        mapPickMode = false
        statusBanner = "GPS locked (±${String.format(Locale.US, "%.1f", locationState.accuracy)} m). Enter actual site chainage." to false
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
        val parsedActual = Chainage.parse(actualChainageInput)
        if (parsedActual == null) {
            statusBanner = "Enter a valid actual site chainage (e.g. 0+060, 2+000, or 196+400)." to true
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
            statusBanner = "Updated correction reference point." to false
        } else {
            val newRef = GlobalChainageCorrectionEngine.createReferencePoint(
                pkg = pkg,
                centreline = cl,
                latitude = lat,
                longitude = lon,
                gpsAccuracyMetres = pendingGpsAccuracy,
                locationSource = pendingLocationSource,
                actualSiteChainageMetres = parsedActual.metres,
                label = referenceLabelInput.trim().takeIf { it.isNotBlank() },
                existingReferenceCount = references.size
            )
            references = references + newRef
            statusBanner = "Added ${newRef.label}: ${newRef.existingChainage.format()} → ${newRef.actualChainage.format()} (${newRef.formattedOffset})" to false
        }

        // Invalidate previous conversion so user re-applies cleanly
        convertedResult = null
        exportedArtifacts = emptyMap()
        actualChainageInput = ""
        referenceLabelInput = ""
    }

    fun executeApplyGlobalCorrection() {
        val pkg = importedPackage ?: return
        val cl = centreline ?: return
        val mdl = currentModel ?: return
        val approvedModel = mdl.copy(isApprovedByUser = true)
        val res = GlobalChainageCorrectionEngine.applyGlobalCorrection(
            pkg = pkg,
            centreline = cl,
            model = approvedModel,
            allowReapplyOnPreviouslyCorrectedFile = pkg.alreadyGlobalCorrected
        )
        if (res.isSuccess) {
            val converted = res.getOrThrow()
            convertedResult = converted
            exportedArtifacts = emptyMap()
            statusBanner = "Global chainage correction applied (${converted.correctedStartChainage.format()} → ${converted.correctedEndChainage.format()}). Ready to export." to false

            // Save conversion record to independent local history
            val gpsAccValues = approvedModel.sortedVerifiedReferences.mapNotNull { it.gpsAccuracyMetres }
            val avgAcc = if (gpsAccValues.isNotEmpty()) gpsAccValues.average().toFloat() else null
            val offsetSummary = when (approvedModel.modelType) {
                GlobalCorrectionModelType.CONSTANT_GLOBAL_OFFSET ->
                    formatSignedMetres(approvedModel.constantOffsetMetres ?: 0L)
                GlobalCorrectionModelType.VARIABLE_GLOBAL_INTERPOLATED ->
                    "${formatSignedMetres(approvedModel.minOffsetMetres)} to ${formatSignedMetres(approvedModel.maxOffsetMetres)}"
            }
            val record = ConversionHistoryRecord(
                id = converted.id,
                originalFileName = pkg.fileName,
                convertedFileName = GlobalKmlKmzExporter.buildExportFileName(converted.baseOutputName, GlobalExportFormat.CTECS_COMPATIBLE_KMZ),
                existingRangeLabel = "${converted.originalStartChainage.format()} – ${converted.originalEndChainage.format()}",
                correctedRangeLabel = "${converted.correctedStartChainage.format()} – ${converted.correctedEndChainage.format()}",
                modelTypeLabel = approvedModel.modelType.label,
                offsetSummary = offsetSummary,
                validationRangeLabel = validationRangeSummary?.preset?.label ?: ValidationRangePreset.ENTIRE_ALIGNMENT.label,
                centrelineStatus = cl.sourceType.label,
                averageGpsAccuracyMetres = avgAcc,
                referenceCount = approvedModel.sortedVerifiedReferences.size,
                referenceSummaries = approvedModel.sortedVerifiedReferences.map {
                    "${it.label}: ${it.existingChainage.format()} → ${it.actualChainage.format()} (${it.formattedOffset})"
                },
                exportFormats = emptyList(),
                validationStatus = if (converted.chainageProgressionValid) "Validated" else "Review Required",
                createdAtMs = converted.appliedAtMs
            )
            scope.launch {
                historyRecords = withContext(Dispatchers.IO) { historyRepo.saveRecord(record) }
            }
        } else {
            statusBanner = (res.exceptionOrNull()?.message ?: "Unable to apply global correction.") to true
        }
    }

    fun exportConvertedFile(format: GlobalExportFormat) {
        val pkg = importedPackage ?: return
        val converted = convertedResult ?: return
        isBusy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                GlobalKmlKmzExporter.exportToDirectory(
                    pkg = pkg,
                    converted = converted,
                    format = format,
                    outputDirectory = historyRepo.exportsDirectory
                )
            }
            isBusy = false
            if (result.isSuccess) {
                val artifact = result.getOrThrow()
                exportedArtifacts = exportedArtifacts + (format to artifact)
                historyRecords = withContext(Dispatchers.IO) {
                    historyRepo.recordExportArtifact(converted.id, artifact)
                }
                statusBanner = "Exported ${artifact.fileName} (${formatFileSizeReadable(artifact.fileSizeBytes)})" to false
            } else {
                statusBanner = "Export failed: ${result.exceptionOrNull()?.message ?: "unknown error"}" to true
            }
        }
    }

    fun shareExportedFile(filePath: String, fileName: String) {
        runCatching {
            val file = File(filePath)
            if (!file.exists()) {
                statusBanner = "File not found on storage. Please re-export." to true
                return
            }
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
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
                    text = "Global Chainage Correction & KMZ Converter",
                    color = colors.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Independent KML/KMZ Alignment Converter",
                    color = colors.textMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (importedPackage != null) {
                IconButton(
                    onClick = {
                        references = emptyList()
                        convertedResult = null
                        exportedArtifacts = emptyMap()
                        pendingLat = null
                        pendingLon = null
                        pendingMatchResult = null
                        selectedInspection = null
                        manualOffsetOverrideInput = ""
                        statusBanner = "Reset calibration session to original imported file." to false
                    },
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

        // Status feedback banner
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
                    .padding(horizontal = 10.dp, vertical = 8.dp),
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

        // Streaming file load progress bar with instant Cancel control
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
            // Independent History Tab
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
            // Main Converter Workflow
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 14.dp)
                    .testTag("gcc_converter_list"),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item { Spacer(modifier = Modifier.height(2.dp)) }

                // STEP 1: Import Existing KML/KMZ Alignment
                item {
                    SectionCard(
                        stepNumber = "1",
                        title = "Import KML / KMZ Alignment",
                        subtitle = "Original file & geographic coordinates are always preserved"
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    filePickerLauncher.launch(arrayOf("*/*"))
                                },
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
                        }

                        val pkg = importedPackage
                        if (pkg != null) {
                            Spacer(modifier = Modifier.height(10.dp))
                            InfoGrid(
                                items = listOf(
                                    "File" to "${pkg.fileName} (${formatFileSizeReadable(pkg.fileSizeBytes)})",
                                    "Existing Range" to "${pkg.existingStartChainage?.format() ?: "N/A"} → ${pkg.existingEndChainage?.format() ?: "N/A"}",
                                    "Chainage Refs" to "${pkg.chainagePlacemarks.size} placemarks",
                                    "Length" to formatLengthKmReadable(pkg.estimatedLengthMetres),
                                    "Centreline" to if (pkg.hasExistingCentreline) "Available" else "Not Found (Auto-Generate)",
                                    "Carriageways" to pkg.carriagewaySummary,
                                    "CRS" to pkg.coordinateSystem,
                                    "Direction" to pkg.alignmentDirection.label
                                )
                            )
                            if (pkg.alreadyGlobalCorrected) {
                                Spacer(modifier = Modifier.height(8.dp))
                                WarningInlineBox(
                                    text = "Previously corrected file detected (${pkg.previousCorrectionNote ?: "CTECS Global Correction"}). Re-importing original source is recommended to avoid double offsets."
                                )
                            }
                            pkg.parseWarnings.forEach { warn ->
                                Spacer(modifier = Modifier.height(6.dp))
                                WarningInlineBox(text = warn)
                            }
                        }
                    }
                }

                // STEP 2: Automatic Centreline Generation
                val pkg = importedPackage
                if (pkg != null) {
                    item {
                        SectionCard(
                            stepNumber = "2",
                            title = "Centreline Generation",
                            subtitle = "Detects existing centreline or builds one from LHS/RHS boundaries"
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
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                OutlinedButton(
                                    onClick = { showGeometryPickerDialog = true },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.height(40.dp)
                                ) {
                                    Text("Select Manual", fontSize = 12.sp, color = colors.textPrimary)
                                }
                            }

                            val cl = centreline
                            if (cl != null) {
                                Spacer(modifier = Modifier.height(10.dp))
                                InfoGrid(
                                    items = listOf(
                                        "Source" to cl.sourceType.label,
                                        "Length" to "${formatLengthKmReadable(cl.totalLengthMetres)} (${cl.points.size} pts)",
                                        "Direction" to cl.direction.label,
                                        "Status" to if (cl.isApproved) "Approved" else "Pending Review"
                                    )
                                )
                                if (cl.averageCorridorWidthMetres != null) {
                                    Text(
                                        text = "Avg carriageway separation: ${String.format(Locale.US, "%.1f", cl.averageCorridorWidthMetres)} m",
                                        color = colors.textMuted,
                                        fontSize = 11.sp,
                                        modifier = Modifier.padding(top = 4.dp)
                                    )
                                }
                                if (cl.excludedGeometryNames.isNotEmpty()) {
                                    Text(
                                        text = "Excluded service/unrelated: ${cl.excludedGeometryNames.take(3).joinToString(", ")}",
                                        color = colors.textMuted,
                                        fontSize = 11.sp,
                                        modifier = Modifier.padding(top = 2.dp)
                                    )
                                }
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
                }

                // STEP 3: GPS Location & Multiple Correction Reference Points (2-5+)
                val cl = centreline
                if (pkg != null && cl != null && cl.points.size >= 2) {
                    item {
                        SectionCard(
                            stepNumber = "3",
                            title = "GPS & Site Chainage References",
                            subtitle = "Add 1–5 verified points to calculate dynamic (+) or (−) offsets"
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

                            // Pending matched location readout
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
                                        Text(
                                            text = String.format(Locale.US, "%.6f, %.6f  (%.1f m lateral)", pendingLat, pendingLon, match.lateralDistanceMetres),
                                            color = colors.textMuted,
                                            fontSize = 11.sp,
                                            fontFamily = FontFamily.Monospace
                                        )
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = "Existing KML/KMZ Chainage: ${Chainage(match.existingFileChainageMetres).format()}",
                                            color = colors.textPrimary,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        // Live preview of dynamic signed offset as user types Actual Site Chainage
                                        val previewActual = Chainage.parse(actualChainageInput)
                                        if (previewActual != null) {
                                            val previewOffset = previewActual.metres - match.existingFileChainageMetres
                                            Text(
                                                text = "Dynamic Offset: ${formatSignedMetres(previewOffset)}  (Actual − Existing)",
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
                                    label = { Text("Actual Site Chainage", fontSize = 12.sp) },
                                    placeholder = { Text("e.g. 0+060 or 2+000", fontSize = 12.sp) },
                                    singleLine = true,
                                    modifier = Modifier.weight(1.2f).testTag("gcc_actual_chainage_input"),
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
                                    label = { Text("Label", fontSize = 12.sp) },
                                    placeholder = { Text("Ref #${references.size + 1}", fontSize = 12.sp) },
                                    singleLine = true,
                                    modifier = Modifier.weight(0.8f),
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
                                        text = if (editingReferenceId != null) "Update Correction Point" else "Add Correction Point",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                if (editingReferenceId != null) {
                                    TextButton(onClick = {
                                        editingReferenceId = null
                                        actualChainageInput = ""
                                        referenceLabelInput = ""
                                    }) {
                                        Text("Cancel", color = colors.textSecondary)
                                    }
                                }
                            }

                            // Configurable consistency tolerance chips
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("Consistency Tolerance", color = colors.textSecondary, fontSize = 11.sp)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf(5.0, 10.0, 15.0, 25.0).forEach { tol ->
                                        val selected = consistencyToleranceMetres == tol
                                        SmallFilterChip(
                                            label = "±${tol.toInt()} m",
                                            selected = selected,
                                            onClick = { consistencyToleranceMetres = tol }
                                        )
                                    }
                                }
                            }

                            // Added References List
                            if (validatedReferences.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(10.dp))
                                HorizontalDivider(color = colors.subtleSeparator)
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = "Calibration Points (${validatedReferences.size})",
                                    color = colors.textPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    validatedReferences.forEach { ref ->
                                        ReferencePointRow(
                                            ref = ref,
                                            onEdit = {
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
                                            onDelete = {
                                                references = references.filterNot { it.id == ref.id }
                                                convertedResult = null
                                                exportedArtifacts = emptyMap()
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // STEP 4: Interactive Map Preview (Always visible once centreline exists)
                    item {
                        SectionCard(
                            stepNumber = "4",
                            title = "Interactive Alignment Preview",
                            subtitle = "Tap any point on the alignment to inspect existing vs corrected chainage"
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
                                model = currentModel,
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
                                        statusBanner = "Map point selected. Enter actual site chainage and tap 'Add Correction Point'." to false
                                    } else {
                                        selectedInspection = GlobalChainageCorrectionEngine.inspectPoint(
                                            pkg = pkg,
                                            centreline = cl,
                                            model = currentModel,
                                            tapPoint = tappedGeo
                                        )
                                    }
                                }
                            )

                            val insp = selectedInspection
                            if (insp != null) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Surface(
                                    color = colors.secondarySurface,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.padding(10.dp)) {
                                        Text(
                                            text = "Inspected Alignment Point • ${insp.matchStatus}",
                                            color = colors.accent,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Spacer(modifier = Modifier.height(4.dp))
                                        InfoGrid(
                                            items = listOf(
                                                "GPS" to String.format(Locale.US, "%.6f, %.6f", insp.point.latitude, insp.point.longitude),
                                                "Along CL" to formatLengthKmReadable(insp.distanceAlongCentrelineMetres),
                                                "Existing Ch" to insp.existingChainage.format(),
                                                "Corrected Ch" to insp.correctedChainage.format(),
                                                "Offset" to formatSignedMetres(insp.calculatedOffsetMetres),
                                                "Lateral" to "${String.format(Locale.US, "%.1f", insp.lateralDistanceMetres)} m"
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // STEP 5: Validation Range & Global Correction Model
                    item {
                        SectionCard(
                            stepNumber = "5",
                            title = "Validation Range & Global Model",
                            subtitle = "Validate a section or apply the approved model across the entire alignment"
                        ) {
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
                                Spacer(modifier = Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedTextField(
                                        value = customStartInput,
                                        onValueChange = {
                                            customStartInput = it
                                            rangeConfig = rangeConfig.copy(customStartExistingMetres = Chainage.parse(it)?.metres)
                                        },
                                        label = { Text("Start Ch", fontSize = 11.sp) },
                                        placeholder = { Text(pkg.existingStartChainage?.format() ?: "0+000", fontSize = 11.sp) },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                    OutlinedTextField(
                                        value = customEndInput,
                                        onValueChange = {
                                            customEndInput = it
                                            rangeConfig = rangeConfig.copy(customEndExistingMetres = Chainage.parse(it)?.metres)
                                        },
                                        label = { Text("End Ch", fontSize = 11.sp) },
                                        placeholder = { Text(pkg.existingEndChainage?.format() ?: "5+000", fontSize = 11.sp) },
                                        singleLine = true,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }

                            validationRangeSummary?.let { summary ->
                                Spacer(modifier = Modifier.height(8.dp))
                                InfoGrid(
                                    items = listOf(
                                        "Existing Range" to "${summary.existingStartChainage.format()} → ${summary.existingEndChainage.format()}",
                                        "Corrected Range" to "${summary.correctedStartChainage.format()} → ${summary.correctedEndChainage.format()}",
                                        "Refs in Range" to "${summary.verifiedReferencesInRangeCount} verified / ${summary.referencesInRangeCount} total",
                                        "Coverage" to formatLengthKmReadable(summary.coverageLengthMetres),
                                        "GPS Status" to summary.gpsMatchStatusLabel,
                                        "Unverified" to if (summary.unverifiedSectionsCount == 0) "None" else "${summary.unverifiedSectionsCount} section(s)"
                                    )
                                )
                            }

                            if (showRangeValidationFeedback != null) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Surface(
                                    color = colors.accent.copy(alpha = 0.12f),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = showRangeValidationFeedback!!,
                                        color = colors.textPrimary,
                                        fontSize = 12.sp,
                                        modifier = Modifier.padding(8.dp)
                                    )
                                }
                            }

                            // Global Correction Model Details
                            val mdl = currentModel
                            if (mdl != null) {
                                Spacer(modifier = Modifier.height(10.dp))
                                HorizontalDivider(color = colors.subtleSeparator)
                                Spacer(modifier = Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = mdl.modelType.label,
                                        color = colors.textPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    StatusBadge(mdl.overallStatus)
                                }
                                Text(
                                    text = mdl.summaryMessage,
                                    color = colors.textSecondary,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(top = 4.dp)
                                )

                                // Extrapolation rule selector for Variable model or partial coverage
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

                                // Optional manual global offset override
                                Spacer(modifier = Modifier.height(8.dp))
                                OutlinedTextField(
                                    value = manualOffsetOverrideInput,
                                    onValueChange = { manualOffsetOverrideInput = it },
                                    label = { Text("Optional Manual Offset Override (metres, e.g. -990 or 2000)", fontSize = 11.sp) },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = colors.accent,
                                        unfocusedBorderColor = colors.subtleSeparator,
                                        focusedTextColor = colors.textPrimary,
                                        unfocusedTextColor = colors.textPrimary
                                    )
                                )

                                mdl.geometryOrOrderErrors.forEach { err ->
                                    Spacer(modifier = Modifier.height(6.dp))
                                    WarningInlineBox(text = err, isError = true)
                                }
                                mdl.largeGapWarnings.forEach { gap ->
                                    Spacer(modifier = Modifier.height(6.dp))
                                    WarningInlineBox(text = gap)
                                }
                                mdl.unverifiedSections.forEach { unv ->
                                    Spacer(modifier = Modifier.height(6.dp))
                                    WarningInlineBox(text = "${unv.existingStartChainage.format()}–${unv.existingEndChainage.format()}: ${unv.reason}")
                                }
                            } else {
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = "Add at least 1 verified calibration point above to generate the global correction model.",
                                    color = colors.textMuted,
                                    fontSize = 12.sp
                                )
                            }

                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        val s = validationRangeSummary
                                        showRangeValidationFeedback = if (s == null) {
                                            "No alignment range available."
                                        } else if (s.isValidated) {
                                            "Validated ${s.preset.label} (${s.existingStartChainage.format()}–${s.existingEndChainage.format()} → ${s.correctedStartChainage.format()}–${s.correctedEndChainage.format()}). ${s.gpsMatchStatusLabel}."
                                        } else {
                                            "Range needs verification: ${s.gpsMatchStatusLabel}. ${s.unverifiedSummary}"
                                        }
                                    },
                                    enabled = validationRangeSummary != null,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.weight(1f).testTag("gcc_validate_range_button")
                                ) {
                                    Text("Validate Range", fontSize = 12.sp, maxLines = 1)
                                }
                                Button(
                                    onClick = { showApplyConfirmDialog = true },
                                    enabled = currentModel != null,
                                    colors = ButtonDefaults.buttonColors(containerColor = colors.accent),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.weight(1.2f).testTag("gcc_correct_entire_button")
                                ) {
                                    Icon(Icons.Default.Verified, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text("Correct Entire Alignment", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }

                // STEP 6: Before & After Comparison Table + Exports + Optional Project Import
                val converted = convertedResult
                if (pkg != null && converted != null) {
                    item {
                        SectionCard(
                            stepNumber = "6",
                            title = "Before & After Comparison",
                            subtitle = "Original geographic coordinates and geometry preserved untouched"
                        ) {
                            ComparisonTable(rows = converted.comparisonRows)
                            converted.validationNotes.forEach { note ->
                                Spacer(modifier = Modifier.height(5.dp))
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
                            stepNumber = "7",
                            title = "Export Converted Alignment",
                            subtitle = "Generate standard KML/KMZ or CTECS-Compatible KMZ"
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                ExportActionRow(
                                    format = GlobalExportFormat.STANDARD_KML,
                                    suggestedName = GlobalKmlKmzExporter.buildExportFileName(converted.baseOutputName, GlobalExportFormat.STANDARD_KML),
                                    artifact = exportedArtifacts[GlobalExportFormat.STANDARD_KML],
                                    enabled = !isBusy,
                                    testTag = "gcc_export_kml_button",
                                    onExport = { exportConvertedFile(GlobalExportFormat.STANDARD_KML) },
                                    onShare = { art -> shareExportedFile(art.filePath, art.fileName) }
                                )
                                ExportActionRow(
                                    format = GlobalExportFormat.STANDARD_KMZ,
                                    suggestedName = GlobalKmlKmzExporter.buildExportFileName(converted.baseOutputName, GlobalExportFormat.STANDARD_KMZ),
                                    artifact = exportedArtifacts[GlobalExportFormat.STANDARD_KMZ],
                                    enabled = !isBusy,
                                    testTag = "gcc_export_kmz_button",
                                    onExport = { exportConvertedFile(GlobalExportFormat.STANDARD_KMZ) },
                                    onShare = { art -> shareExportedFile(art.filePath, art.fileName) }
                                )
                                ExportActionRow(
                                    format = GlobalExportFormat.CTECS_COMPATIBLE_KMZ,
                                    suggestedName = GlobalKmlKmzExporter.buildExportFileName(converted.baseOutputName, GlobalExportFormat.CTECS_COMPATIBLE_KMZ),
                                    artifact = exportedArtifacts[GlobalExportFormat.CTECS_COMPATIBLE_KMZ],
                                    enabled = !isBusy,
                                    highlight = true,
                                    testTag = "gcc_export_ctecs_kmz_button",
                                    onExport = { exportConvertedFile(GlobalExportFormat.CTECS_COMPATIBLE_KMZ) },
                                    onShare = { art -> shareExportedFile(art.filePath, art.fileName) }
                                )
                            }

                            // Optional Import into Existing CTECS Project (Never automatic!)
                            if (onImportIntoActiveProject != null) {
                                Spacer(modifier = Modifier.height(12.dp))
                                HorizontalDivider(color = colors.subtleSeparator)
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    text = "Optional CTECS Project Import",
                                    color = colors.textPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = if (activeProject != null) {
                                        "Active project: ${activeProject.name} (${activeProject.projectCode.ifBlank { activeProject.id }}). Existing alignments will not be replaced automatically."
                                    } else {
                                        "No active CTECS project selected. Activate a project in Project Management to import directly."
                                    },
                                    color = colors.textMuted,
                                    fontSize = 11.sp,
                                    modifier = Modifier.padding(top = 2.dp, bottom = 8.dp)
                                )
                                OutlinedButton(
                                    onClick = { showProjectImportDialog = true },
                                    enabled = activeProject != null && !isBusy,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier.fillMaxWidth().testTag("gcc_import_into_project_button")
                                ) {
                                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Import Corrected Alignment into Project", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }

                item { Spacer(modifier = Modifier.height(24.dp)) }
            }
        }
    }

    // Manual Centreline Source Picker Dialog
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
                                        "${geom.carriagewayClass.label} • ${geom.geometryType.label} • ${formatLengthKmReadable(geom.lengthMetres)}",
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

    // Explicit Confirmation Dialog before Applying Global Correction
    if (showApplyConfirmDialog && importedPackage != null && centreline != null && currentModel != null) {
        val pkg = importedPackage!!
        val cl = centreline!!
        val mdl = currentModel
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
                    Text("Model: ${mdl.modelType.label}", color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text("Verified References: ${mdl.sortedVerifiedReferences.size}", color = colors.textSecondary, fontSize = 12.sp)
                    mdl.sortedVerifiedReferences.forEach { ref ->
                        Text(
                            "• ${ref.label}: ${ref.existingChainage.format()} → ${ref.actualChainage.format()} (${ref.formattedOffset})",
                            color = colors.textSecondary,
                            fontSize = 11.sp
                        )
                    }
                    HorizontalDivider(color = colors.subtleSeparator)
                    Text(
                        "Range: ${pkg.existingStartChainage?.format() ?: "0+000"}–${pkg.existingEndChainage?.format() ?: "N/A"} → ${previewStart.format()}–${previewEnd.format()}",
                        color = colors.accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (mdl.unverifiedSections.isNotEmpty()) {
                        Text(
                            "Extrapolation / Unverified: ${mdl.unverifiedSections.size} section(s) using '${mdl.extrapolationRule.label}'.",
                            color = colors.warning,
                            fontSize = 11.sp
                        )
                    }
                    Text(
                        "Original file & geographic coordinates will remain completely untouched.",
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

    // Optional Explicit Confirmation Dialog for Importing Converted KMZ into Active CTECS Project
    if (showProjectImportDialog && activeProject != null && importedPackage != null && convertedResult != null) {
        val converted = convertedResult!!
        val ctecsFileName = GlobalKmlKmzExporter.buildExportFileName(converted.baseOutputName, GlobalExportFormat.CTECS_COMPATIBLE_KMZ)
        AlertDialog(
            onDismissRequest = { showProjectImportDialog = false },
            containerColor = colors.surface,
            title = { Text("Import Corrected Alignment into Project?", color = colors.textPrimary, fontWeight = FontWeight.Bold, fontSize = 16.sp) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Active Project: ${activeProject.name} (${activeProject.projectCode.ifBlank { activeProject.id }})", color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Text("Converted File: $ctecsFileName", color = colors.textSecondary, fontSize = 12.sp)
                    Text(
                        "Corrected Chainage Range: ${converted.correctedStartChainage.format()} → ${converted.correctedEndChainage.format()}",
                        color = colors.accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    WarningInlineBox(
                        text = "Conflict Notice: Importing sets this CTECS-Compatible KMZ as the project's primary alignment. Existing local chainage calibrations linked to previous alignments will remain separate — review calibrations after importing."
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
                                val existingArt = exportedArtifacts[GlobalExportFormat.CTECS_COMPATIBLE_KMZ]
                                if (existingArt != null && File(existingArt.filePath).exists()) {
                                    Result.success(existingArt)
                                } else {
                                    GlobalKmlKmzExporter.exportToDirectory(
                                        pkg = importedPackage!!,
                                        converted = converted,
                                        format = GlobalExportFormat.CTECS_COMPATIBLE_KMZ,
                                        outputDirectory = historyRepo.exportsDirectory
                                    )
                                }
                            }
                            if (exportRes.isSuccess) {
                                val art = exportRes.getOrThrow()
                                exportedArtifacts = exportedArtifacts + (GlobalExportFormat.CTECS_COMPATIBLE_KMZ to art)
                                historyRecords = withContext(Dispatchers.IO) {
                                    historyRepo.recordExportArtifact(converted.id, art)
                                }
                                onImportIntoActiveProject?.invoke(File(art.filePath), art.fileName) { ok, msg ->
                                    isBusy = false
                                    statusBanner = msg to !ok
                                }
                            } else {
                                isBusy = false
                                statusBanner = "Could not prepare CTECS-Compatible KMZ: ${exportRes.exceptionOrNull()?.message}" to true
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
    onClick: () -> Unit
) {
    val colors = CtecsTheme.colors
    Surface(
        color = if (selected) colors.accent else colors.secondarySurface,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier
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
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
        )
    }
}

@Composable
private fun StatusBadge(status: ReferenceValidationStatus) {
    val colors = CtecsTheme.colors
    val tint = when (status) {
        ReferenceValidationStatus.VERIFIED,
        ReferenceValidationStatus.OFFSET_CONSISTENT -> colors.success
        ReferenceValidationStatus.OFFSET_VARIATION_DETECTED -> colors.accent
        ReferenceValidationStatus.LOW_GPS_ACCURACY,
        ReferenceValidationStatus.REVIEW_REQUIRED -> colors.warning
        ReferenceValidationStatus.INVALID_REFERENCE -> colors.error
        ReferenceValidationStatus.GPS_MATCH_PENDING -> colors.textMuted
    }
    Surface(
        color = tint.copy(alpha = 0.15f),
        shape = RoundedCornerShape(6.dp)
    ) {
        Text(
            text = status.label,
            color = tint,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
        )
    }
}

@Composable
private fun ReferencePointRow(
    ref: CorrectionReferencePoint,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = CtecsTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(colors.secondarySurface)
            .padding(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(ref.label, color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                StatusBadge(ref.status)
            }
            Row {
                IconButton(onClick = onEdit, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.Edit, contentDescription = "Edit reference", tint = colors.textSecondary, modifier = Modifier.size(16.dp))
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete reference", tint = colors.error, modifier = Modifier.size(16.dp))
                }
            }
        }
        Text(
            text = "Existing ${ref.existingChainage.format()}  →  Actual ${ref.actualChainage.format()}   (${ref.formattedOffset})",
            color = colors.textPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace
        )
        Text(
            text = buildString {
                append(ref.matchedCarriageway.label)
                append(" • ")
                append(ref.locationSource.label)
                ref.gpsAccuracyMetres?.let { append(" ±${String.format(Locale.US, "%.1f", it)} m") }
                append(" • Lat ${String.format(Locale.US, "%.5f", ref.latitude)}, Lon ${String.format(Locale.US, "%.5f", ref.longitude)}")
            },
            color = colors.textMuted,
            fontSize = 10.sp
        )
        ref.validationMessages.firstOrNull()?.let { msg ->
            Text(
                text = msg,
                color = colors.textSecondary,
                fontSize = 11.sp,
                modifier = Modifier.padding(top = 3.dp)
            )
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
    testTag: String,
    onExport: () -> Unit,
    onShare: (ExportedAlignmentArtifact) -> Unit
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
                Text(format.label, color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text(
                    suggestedName,
                    color = colors.textMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
                        fontSize = 12.sp
                    )
                }
                if (artifact != null) {
                    IconButton(onClick = { onShare(artifact) }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Share, contentDescription = "Share ${artifact.fileName}", tint = colors.accent, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
        if (artifact != null) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "${artifact.validationSummary} • ${formatFileSizeReadable(artifact.fileSizeBytes)}",
                color = if (artifact.ctecsParserValidated) colors.success else colors.warning,
                fontSize = 11.sp
            )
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
                Text("No Global Conversions Yet", color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "Converted KML/KMZ alignments and verification metadata will appear here separately from Local Chainage Calibration.",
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
                        "Model" to "${rec.modelTypeLabel} (${rec.offsetSummary})",
                        "Validation" to "${rec.validationRangeLabel} • ${rec.validationStatus}",
                        "Centreline" to rec.centrelineStatus,
                        "References" to "${rec.referenceCount} pts" + (rec.averageGpsAccuracyMetres?.let { " (avg ±${String.format(Locale.US, "%.1f", it)} m)" } ?: "")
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
