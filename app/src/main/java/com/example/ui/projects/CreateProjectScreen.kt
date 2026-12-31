package com.example.ui.projects

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AltRoute
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.model.Chainage
import com.example.model.ManagedProject
import com.example.model.ProjectCameraConfig
import com.example.model.RouteData
import com.example.ui.MainViewModel
import com.example.ui.routes.ActiveRouteCard
import com.example.ui.routes.KmlUrlImportDialog
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.PencilRulerOrientation
import com.example.ui.theme.PencilScaleRuler
import com.example.ui.theme.PencilStrokeStyle
import com.example.ui.theme.ctecsBorderlessInputColors
import com.example.ui.theme.pencilDraftingSheetBackground
import com.example.ui.theme.rememberDialogColors
import java.util.Locale

/**
 * Minimalist, high-density Create New Project form.
 *
 * Preserves every project field, validation rule, multi-file KMZ/KML/URL alignment staging,
 * original file storage, and adds direct Survey Mode launch to record a new KMZ via GPS
 * without creating a separate project.
 */
@Composable
fun CreateProjectScreen(
    viewModel: MainViewModel,
    onCancel: () -> Unit,
    onProjectCreated: (ManagedProject) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    val context = LocalContext.current
    val isImporting by viewModel.isImportingRoute.collectAsStateWithLifecycle()
    val importStatus by viewModel.routeImportStatus.collectAsStateWithLifecycle()
    val importError by viewModel.routeImportError.collectAsStateWithLifecycle()
    val savedDraft by viewModel.createProjectDraft.collectAsStateWithLifecycle()

    // Restore form state cleanly when returning from Survey Mode (empty for a fresh form)
    val initialDraft = remember { viewModel.createProjectDraft.value }
    var projectId by remember { mutableStateOf(initialDraft?.projectId ?: "") }
    var projectName by remember { mutableStateOf(initialDraft?.projectName ?: "") }
    var stretchName by remember { mutableStateOf(initialDraft?.stretchName ?: "") }
    var workType by remember { mutableStateOf(initialDraft?.workType ?: "") }
    var natureOfWork by remember { mutableStateOf(initialDraft?.natureOfWork ?: "") }
    var laneConfig by remember { mutableStateOf(initialDraft?.laneConfig ?: "") }
    var startChainage by remember { mutableStateOf(initialDraft?.startChainage ?: "") }
    var endChainage by remember { mutableStateOf(initialDraft?.endChainage ?: "") }

    val stagedRoutes = remember {
        mutableStateListOf<RouteData>().apply {
            initialDraft?.stagedRoutes?.let { addAll(it) }
        }
    }
    val stagedUrls = remember {
        mutableStateListOf<String>().apply {
            initialDraft?.stagedUrls?.let { addAll(it) }
        }
    }
    val generatedSurveyRouteIds = remember {
        mutableStateListOf<String>().apply {
            initialDraft?.generatedSurveyRouteIds?.let { addAll(it) }
        }
    }
    var primaryRouteId by remember { mutableStateOf(initialDraft?.primaryRouteId) }
    var activateImmediately by remember { mutableStateOf(initialDraft?.activateImmediately ?: true) }
    var formError by remember { mutableStateOf<String?>(null) }

    // Synchronize any newly generated Survey KMZ returned via draft update while mounted
    LaunchedEffect(savedDraft?.stagedRoutes, savedDraft?.generatedSurveyRouteIds) {
        val draft = savedDraft ?: return@LaunchedEffect
        draft.stagedRoutes.forEach { incoming ->
            if (stagedRoutes.none { it.id == incoming.id }) {
                stagedRoutes.add(incoming)
            }
        }
        draft.generatedSurveyRouteIds.forEach { id ->
            if (id !in generatedSurveyRouteIds) {
                generatedSurveyRouteIds.add(id)
            }
        }
        if (primaryRouteId == null && draft.primaryRouteId != null) {
            primaryRouteId = draft.primaryRouteId
        }
    }

    var showUrlDialog by remember { mutableStateOf(false) }
    var previewRoute by remember { mutableStateOf<RouteData?>(null) }
    var routeConfirmReplace by remember { mutableStateOf<RouteData?>(null) }
    var routePendingReplaceId by remember { mutableStateOf<String?>(null) }
    var routeConfirmRemove by remember { mutableStateOf<RouteData?>(null) }

    val buildDraftSnapshot: () -> MainViewModel.CreateProjectFormDraft = {
        MainViewModel.CreateProjectFormDraft(
            projectId = projectId,
            projectName = projectName,
            stretchName = stretchName,
            workType = workType,
            natureOfWork = natureOfWork,
            laneConfig = laneConfig,
            startChainage = startChainage,
            endChainage = endChainage,
            stagedRoutes = stagedRoutes.toList(),
            stagedUrls = stagedUrls.toList(),
            primaryRouteId = primaryRouteId,
            generatedSurveyRouteIds = generatedSurveyRouteIds.toSet(),
            activateImmediately = activateImmediately
        )
    }

    val cleanupAndCancel = {
        stagedRoutes.forEach { viewModel.deleteStagedAlignment(it.id) }
        stagedRoutes.clear()
        stagedUrls.clear()
        generatedSurveyRouteIds.clear()
        viewModel.clearCreateProjectDraft()
        onCancel()
    }

    BackHandler(onBack = cleanupAndCancel)

    val handleImportUri: (Uri, String?) -> Unit = { uri, expectedExt ->
        val fileName = resolveFileName(context, uri)
        val lower = fileName.lowercase(Locale.US)
        if (expectedExt != null && !lower.endsWith(".$expectedExt") && !lower.endsWith(".kmz") && !lower.endsWith(".kml")) {
            formError = "Please select a valid .kmz or .kml alignment file."
        } else {
            formError = null
            viewModel.stageAlignmentFromUri(uri, fileName) { result ->
                result.onSuccess { routeData ->
                    stagedRoutes.add(routeData)
                    if (primaryRouteId == null) primaryRouteId = routeData.id
                    viewModel.saveCreateProjectDraft(buildDraftSnapshot())
                }
            }
        }
    }

    val kmzPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) handleImportUri(uri, "kmz")
    }
    val kmlPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) handleImportUri(uri, "kml")
    }
    val replacePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val oldId = routePendingReplaceId
        routePendingReplaceId = null
        if (uri != null && oldId != null) {
            val fileName = resolveFileName(context, uri)
            viewModel.stageAlignmentFromUri(uri, fileName) { result ->
                result.onSuccess { newRoute ->
                    val idx = stagedRoutes.indexOfFirst { it.id == oldId }
                    if (idx >= 0) stagedRoutes[idx] = newRoute else stagedRoutes.add(newRoute)
                    generatedSurveyRouteIds.remove(oldId)
                    if (primaryRouteId == oldId) primaryRouteId = newRoute.id
                    viewModel.deleteStagedAlignment(oldId)
                    viewModel.saveCreateProjectDraft(buildDraftSnapshot())
                }
            }
        }
    }

    val idDuplicateError = remember(projectId) {
        val trimmed = projectId.trim()
        if (trimmed.isNotEmpty() && !viewModel.isProjectIdAvailable(trimmed)) {
            "Project ID '$trimmed' already exists."
        } else null
    }
    val chainageRangeError = remember(startChainage, endChainage) {
        ManagedProject.validateChainageRange(startChainage, endChainage)
    }
    val calculatedLengthKm = remember(startChainage, endChainage, chainageRangeError) {
        if (chainageRangeError != null) return@remember null
        val s = Chainage.parse(startChainage.trim()) ?: return@remember null
        val e = Chainage.parse(endChainage.trim()) ?: return@remember null
        if (e.metres > s.metres) (e.metres - s.metres) / 1000.0 else null
    }

    val headerBg = if (c.isDark) Color(0xFF05070A) else c.background
    val screenBg = if (c.isDark) Color(0xFF000000) else c.background
    val fieldBg = if (c.isDark) Color(0xFF0E1217) else c.surface
    val fieldColors = ctecsBorderlessInputColors(containerColor = fieldBg, accentColor = c.accent)

    Column(
        modifier = modifier
            .fillMaxSize()
            .then(
                if (c.isPencilArt) Modifier.pencilDraftingSheetBackground(enabled = true, isDarkGraphite = c.isDark)
                else Modifier.background(screenBg)
            )
            .imePadding()
            .testTag("create_project_screen")
    ) {
        // 1. Fixed Compact Header
        Surface(
            color = headerBg,
            tonalElevation = 0.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.statusBarsPadding()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = cleanupAndCancel,
                        modifier = Modifier.testTag("create_project_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = c.textPrimary,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Create New Project",
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = c.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Project details & alignment",
                            fontSize = 11.5.sp,
                            color = c.textSecondary,
                            maxLines = 1
                        )
                    }
                }
                if (c.isPencilArt) {
                    PencilScaleRuler(
                        orientation = PencilRulerOrientation.HORIZONTAL,
                        tickStep = 12.dp,
                        showLabels = false,
                        style = PencilStrokeStyle.FINE_GRAPHITE,
                        modifier = Modifier.padding(horizontal = 8.dp)
                    )
                } else {
                    HorizontalDivider(thickness = 0.5.dp, color = c.subtleSeparator)
                }
            }
        }

        // Single continuous smooth vertical scroll (no nested scroll containers)
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 620.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                // 2. Basic Project Details
                CompactSectionLabel("BASIC PROJECT DETAILS")

                CompactFormField(
                    value = projectId,
                    onValueChange = { projectId = it; formError = null },
                    label = "Project ID *",
                    placeholder = "e.g. NH44-HYD-01",
                    isError = idDuplicateError != null,
                    errorMessage = idDuplicateError,
                    fieldBg = fieldBg,
                    fieldColors = fieldColors,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Characters,
                        imeAction = ImeAction.Next
                    ),
                    testTag = "create_project_id_input"
                )
                CompactFormField(
                    value = projectName,
                    onValueChange = { projectName = it; formError = null },
                    label = "Project Name *",
                    placeholder = "Highway project name",
                    fieldBg = fieldBg,
                    fieldColors = fieldColors,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        imeAction = ImeAction.Next
                    ),
                    testTag = "create_project_name_input"
                )
                CompactFormField(
                    value = stretchName,
                    onValueChange = { stretchName = it },
                    label = "Stretch Name",
                    placeholder = "Optional section or corridor",
                    fieldBg = fieldBg,
                    fieldColors = fieldColors,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        imeAction = ImeAction.Next
                    ),
                    testTag = "create_project_stretch_input"
                )

                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = c.subtleSeparator,
                    modifier = Modifier.padding(vertical = 2.dp)
                )

                // 3. Work Configuration (Work Type, Nature of Work, Chainage Range, Lane Config)
                CompactSectionLabel("WORK CONFIGURATION")

                ProjectDropdownWithCustom(
                    label = "Work Type",
                    options = ManagedProject.WORK_TYPE_OPTIONS,
                    value = workType,
                    onValueChange = { workType = it },
                    testTagPrefix = "create_project_work_type"
                )
                ProjectDropdownWithCustom(
                    label = "Nature of Work",
                    options = ManagedProject.NATURE_OF_WORK_OPTIONS,
                    value = natureOfWork,
                    onValueChange = { natureOfWork = it },
                    testTagPrefix = "create_project_nature"
                )

                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val stackChainage = maxWidth < 310.dp
                    if (stackChainage) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            CompactFormField(
                                value = startChainage,
                                onValueChange = { startChainage = it; formError = null },
                                label = "Start Chainage",
                                placeholder = "168+100",
                                isError = chainageRangeError != null,
                                fieldBg = fieldBg,
                                fieldColors = fieldColors,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Ascii,
                                    imeAction = ImeAction.Next
                                ),
                                testTag = "create_project_start_ch_input"
                            )
                            CompactFormField(
                                value = endChainage,
                                onValueChange = { endChainage = it; formError = null },
                                label = "End Chainage",
                                placeholder = "192+500",
                                isError = chainageRangeError != null,
                                fieldBg = fieldBg,
                                fieldColors = fieldColors,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Ascii,
                                    imeAction = ImeAction.Done
                                ),
                                testTag = "create_project_end_ch_input"
                            )
                        }
                    } else {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            CompactFormField(
                                value = startChainage,
                                onValueChange = { startChainage = it; formError = null },
                                label = "Start Chainage",
                                placeholder = "168+100",
                                isError = chainageRangeError != null,
                                fieldBg = fieldBg,
                                fieldColors = fieldColors,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Ascii,
                                    imeAction = ImeAction.Next
                                ),
                                testTag = "create_project_start_ch_input",
                                modifier = Modifier.weight(1f)
                            )
                            CompactFormField(
                                value = endChainage,
                                onValueChange = { endChainage = it; formError = null },
                                label = "End Chainage",
                                placeholder = "192+500",
                                isError = chainageRangeError != null,
                                fieldBg = fieldBg,
                                fieldColors = fieldColors,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Ascii,
                                    imeAction = ImeAction.Done
                                ),
                                testTag = "create_project_end_ch_input",
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                AnimatedVisibility(
                    visible = chainageRangeError != null || calculatedLengthKm != null,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    if (chainageRangeError != null) {
                        Text(chainageRangeError, fontSize = 11.sp, color = c.error)
                    } else if (calculatedLengthKm != null) {
                        Text(
                            text = String.format(Locale.US, "Stretch length: %.3f km", calculatedLengthKm),
                            fontSize = 11.sp,
                            color = c.success,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                ProjectDropdownWithCustom(
                    label = "Lane Configuration",
                    options = ManagedProject.LANE_CONFIGURATION_OPTIONS,
                    value = laneConfig,
                    onValueChange = { laneConfig = it },
                    testTagPrefix = "create_project_lane"
                )

                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = c.subtleSeparator,
                    modifier = Modifier.padding(vertical = 2.dp)
                )

                // 4. Highway Alignment – KMZ / KML / URL + START SURVEY
                CompactSectionLabel("HIGHWAY ALIGNMENT")

                // Compact segmented-style upload controls
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = fieldBg,
                    border = BorderStroke(0.8.dp, c.subtleSeparator),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AlignmentSegmentButton(
                            label = "KMZ",
                            icon = Icons.Default.UploadFile,
                            enabled = !isImporting,
                            onClick = { kmzPicker.launch(arrayOf("*/*")) },
                            accentTint = c.accent,
                            testTag = "create_project_upload_kmz_button",
                            modifier = Modifier.weight(1f)
                        )
                        Box(
                            modifier = Modifier
                                .width(0.8.dp)
                                .height(26.dp)
                                .background(c.subtleSeparator)
                        )
                        AlignmentSegmentButton(
                            label = "KML",
                            icon = Icons.Default.UploadFile,
                            enabled = !isImporting,
                            onClick = { kmlPicker.launch(arrayOf("*/*")) },
                            accentTint = c.textPrimary,
                            testTag = "create_project_upload_kml_button",
                            modifier = Modifier.weight(1f)
                        )
                        Box(
                            modifier = Modifier
                                .width(0.8.dp)
                                .height(26.dp)
                                .background(c.subtleSeparator)
                        )
                        AlignmentSegmentButton(
                            label = "URL",
                            icon = Icons.Default.Link,
                            enabled = !isImporting,
                            onClick = { showUrlDialog = true },
                            accentTint = c.textPrimary,
                            testTag = "create_project_add_url_button",
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // NEW Primary Action: START SURVEY (records new KMZ using GPS & attaches back here)
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = c.accent.copy(alpha = if (c.isDark) 0.16f else 0.10f),
                    border = BorderStroke(1.dp, c.accent.copy(alpha = 0.7f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 52.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = !isImporting) {
                            formError = null
                            viewModel.launchSurveyForNewProject(buildDraftSnapshot())
                        }
                        .testTag("create_project_start_survey_button")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(c.accent),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.AltRoute,
                                contentDescription = "Start Survey",
                                tint = c.onAccent,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "START SURVEY",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = c.accent,
                                letterSpacing = 0.6.sp
                            )
                            Text(
                                text = "Create new highway alignment using GPS",
                                fontSize = 11.sp,
                                color = c.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = null,
                            tint = c.accent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                if (isImporting) {
                    LinearProgressIndicator(
                        color = c.accent,
                        trackColor = c.subtleSeparator,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                    )
                }
                importStatus?.let {
                    Text(it, fontSize = 11.sp, color = c.success, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                importError?.let {
                    Text(it, fontSize = 11.sp, color = c.error, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }

                // Compact attached alignment files list
                AnimatedVisibility(
                    visible = stagedRoutes.isNotEmpty(),
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(0.6.dp, c.subtleSeparator, RoundedCornerShape(8.dp))
                            .background(fieldBg, RoundedCornerShape(8.dp))
                    ) {
                        stagedRoutes.forEachIndexed { idx, route ->
                            val isPrimary = primaryRouteId == route.id || (primaryRouteId == null && idx == 0)
                            val isSurveyGenerated = route.id in generatedSurveyRouteIds
                            val chainageMeta = if (route.startChainage != null && route.endChainage != null) {
                                "${route.startChainage.format()}–${route.endChainage.format()}"
                            } else {
                                "${route.alignments.size} line(s)"
                            }
                            if (idx > 0) HorizontalDivider(thickness = 0.5.dp, color = c.subtleSeparator)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 10.dp, end = 2.dp, top = 6.dp, bottom = 6.dp)
                                    .testTag("staged_alignment_${route.id}"),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = if (isSurveyGenerated) Icons.Default.GpsFixed else Icons.Default.CheckCircle,
                                    contentDescription = if (isSurveyGenerated) "GPS Survey KMZ" else "Attached alignment",
                                    tint = if (isSurveyGenerated) c.accent else c.success,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Text(
                                            text = route.fileName,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = c.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        if (isPrimary) {
                                            Text(
                                                text = "PRIMARY",
                                                fontSize = 8.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = c.success,
                                                modifier = Modifier
                                                    .background(c.success.copy(alpha = 0.14f), RoundedCornerShape(4.dp))
                                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        text = buildString {
                                            append(if (isSurveyGenerated) "GPS Survey KMZ" else "Attached")
                                            append(" • $chainageMeta • ${route.markers.size} pts")
                                        },
                                        fontSize = 10.5.sp,
                                        color = if (isSurveyGenerated) c.accent else c.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (!isPrimary) {
                                    TextButton(
                                        onClick = { primaryRouteId = route.id },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    ) {
                                        Text("Primary", fontSize = 10.5.sp, color = c.accent, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                                IconButton(
                                    onClick = { previewRoute = route },
                                    modifier = Modifier.testTag("preview_alignment_${route.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Map,
                                        contentDescription = "Preview ${route.fileName}",
                                        tint = c.textPrimary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { routeConfirmReplace = route },
                                    modifier = Modifier.testTag("replace_alignment_${route.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.SwapHoriz,
                                        contentDescription = "Replace ${route.fileName}",
                                        tint = c.textSecondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { routeConfirmRemove = route },
                                    modifier = Modifier.testTag("remove_alignment_${route.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Delete,
                                        contentDescription = "Remove ${route.fileName}",
                                        tint = c.error,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = c.subtleSeparator,
                    modifier = Modifier.padding(vertical = 2.dp)
                )

                // 5. Active Project Toggle & Create Project Button
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { activateImmediately = !activateImmediately }
                        .testTag("create_project_activate_checkbox_row")
                ) {
                    Checkbox(
                        checked = activateImmediately,
                        onCheckedChange = { activateImmediately = it },
                        colors = CheckboxDefaults.colors(
                            checkedColor = c.accent,
                            checkmarkColor = c.onAccent,
                            uncheckedColor = c.textMuted
                        )
                    )
                    Text(
                        text = "Set as Active Project immediately",
                        fontSize = 13.sp,
                        color = c.textPrimary,
                        modifier = Modifier.padding(end = 8.dp)
                    )
                }

                formError?.let {
                    Text(
                        text = it,
                        fontSize = 11.5.sp,
                        color = c.error,
                        fontWeight = FontWeight.Medium
                    )
                }

                Button(
                    onClick = {
                        val cleanId = projectId.trim()
                        val cleanName = projectName.trim()
                        when {
                            cleanId.isEmpty() -> {
                                formError = "Please enter a unique Project ID."
                                return@Button
                            }
                            !viewModel.isProjectIdAvailable(cleanId) -> {
                                formError = "Project ID '$cleanId' already exists."
                                return@Button
                            }
                            cleanName.isEmpty() -> {
                                formError = "Please enter a Project Name."
                                return@Button
                            }
                            chainageRangeError != null -> {
                                formError = chainageRangeError
                                return@Button
                            }
                        }

                        val routeIds = stagedRoutes.map { it.id }
                        val resolvedPrimary = primaryRouteId?.takeIf { it in routeIds } ?: routeIds.firstOrNull()
                        val cleanWorkType = workType.trim()
                        val draft = ManagedProject(
                            id = cleanId,
                            projectCode = cleanId,
                            name = cleanName,
                            location = stretchName.trim(),
                            workType = cleanWorkType,
                            natureOfWork = natureOfWork.trim(),
                            laneConfiguration = laneConfig.trim(),
                            startChainage = startChainage.trim(),
                            endChainage = endChainage.trim(),
                            associatedRouteIds = routeIds,
                            primaryRouteId = resolvedPrimary,
                            alignmentUrls = stagedUrls.distinct(),
                            cameraConfig = ProjectCameraConfig(defaultWorkType = cleanWorkType)
                        )
                        viewModel.createManagedProject(draft, activateImmediately = activateImmediately) { created ->
                            viewModel.clearCreateProjectDraft()
                            onProjectCreated(created)
                        }
                    },
                    enabled = !isImporting,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = c.accent,
                        contentColor = c.onAccent
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("create_project_save_button")
                ) {
                    Text(
                        text = "Create Project",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        letterSpacing = 0.2.sp
                    )
                }

                // Breathing room so the bottom navigation bar never covers the final button
                Spacer(Modifier.height(14.dp))
            }
        }
    }

    if (showUrlDialog) {
        KmlUrlImportDialog(
            onDismiss = { showUrlDialog = false },
            onImportUrl = { url ->
                showUrlDialog = false
                viewModel.stageAlignmentFromUrl(url) { result ->
                    result.onSuccess { routeData ->
                        stagedRoutes.add(routeData)
                        if (url.trim() !in stagedUrls) stagedUrls.add(url.trim())
                        if (primaryRouteId == null) primaryRouteId = routeData.id
                        viewModel.saveCreateProjectDraft(buildDraftSnapshot())
                    }
                }
            }
        )
    }

    previewRoute?.let { route ->
        AlignmentMapPreviewDialog(
            routeData = route,
            onDismiss = { previewRoute = null }
        )
    }

    routeConfirmReplace?.let { target ->
        val dialogColors = rememberDialogColors()
        AlertDialog(
            onDismissRequest = { routeConfirmReplace = null },
            shape = dialogColors.shape,
            containerColor = dialogColors.containerColor,
            title = { Text("Replace Alignment File?", fontWeight = FontWeight.Bold, color = dialogColors.titleColor) },
            text = { Text("Replace '${target.fileName}' with another KMZ/KML file?", color = dialogColors.textSecondaryColor, fontSize = 13.sp) },
            confirmButton = {
                TextButton(onClick = {
                    routePendingReplaceId = target.id
                    routeConfirmReplace = null
                    replacePicker.launch(arrayOf("*/*"))
                }) { Text("Choose File", color = c.accent, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { routeConfirmReplace = null }) { Text("Cancel", color = dialogColors.textSecondaryColor) }
            }
        )
    }

    routeConfirmRemove?.let { target ->
        val dialogColors = rememberDialogColors()
        AlertDialog(
            onDismissRequest = { routeConfirmRemove = null },
            shape = dialogColors.shape,
            containerColor = dialogColors.containerColor,
            title = { Text("Remove Alignment File?", fontWeight = FontWeight.Bold, color = dialogColors.titleColor) },
            text = { Text("Remove '${target.fileName}' from this project?", color = dialogColors.textSecondaryColor, fontSize = 13.sp) },
            confirmButton = {
                TextButton(onClick = {
                    stagedRoutes.removeAll { it.id == target.id }
                    generatedSurveyRouteIds.remove(target.id)
                    if (primaryRouteId == target.id) {
                        primaryRouteId = stagedRoutes.firstOrNull()?.id
                    }
                    viewModel.deleteStagedAlignment(target.id)
                    viewModel.saveCreateProjectDraft(buildDraftSnapshot())
                    routeConfirmRemove = null
                }) { Text("Remove", color = c.error, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { routeConfirmRemove = null }) { Text("Cancel", color = dialogColors.textSecondaryColor) }
            }
        )
    }
}

@Composable
private fun CompactSectionLabel(text: String) {
    val c = CtecsTheme.colors
    Text(
        text = text,
        fontSize = 10.5.sp,
        fontWeight = FontWeight.Bold,
        color = c.accent,
        letterSpacing = 0.8.sp,
        modifier = Modifier.padding(top = 2.dp)
    )
}

@Composable
private fun CompactFormField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    fieldBg: Color,
    fieldColors: androidx.compose.material3.TextFieldColors,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    errorMessage: String? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    testTag: String
) {
    val c = CtecsTheme.colors
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = { Text(label, fontSize = 12.sp) },
            placeholder = { Text(placeholder, color = c.textMuted, fontSize = 12.5.sp) },
            isError = isError,
            singleLine = true,
            shape = RoundedCornerShape(8.dp),
            keyboardOptions = keyboardOptions,
            colors = fieldColors,
            textStyle = androidx.compose.ui.text.TextStyle(
                fontSize = 13.5.sp,
                color = c.textPrimary,
                fontWeight = FontWeight.Normal
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag(testTag)
        )
        if (!errorMessage.isNullOrBlank()) {
            Text(errorMessage, fontSize = 10.5.sp, color = c.error, modifier = Modifier.padding(start = 4.dp))
        }
    }
}

@Composable
private fun AlignmentSegmentButton(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    onClick: () -> Unit,
    accentTint: Color,
    testTag: String,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp)
            .testTag(testTag),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) accentTint else accentTint.copy(alpha = 0.4f),
            modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (enabled) accentTint else accentTint.copy(alpha = 0.4f),
            maxLines = 1
        )
    }
}

/**
 * Reusable compact dropdown with optional "Custom / Manual Input" text entry.
 * Shared across CreateProjectScreen and ProjectInformationSection.
 */
@Composable
internal fun ProjectDropdownWithCustom(
    label: String,
    options: List<String>,
    value: String,
    onValueChange: (String) -> Unit,
    testTagPrefix: String,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    val fieldBg = if (c.isDark) Color(0xFF0E1217) else c.surface
    val presetOptions = remember(options) { options.filter { it != ManagedProject.CUSTOM_OPTION_LABEL } }
    var expanded by remember { mutableStateOf(false) }
    var customMode by remember(value) {
        mutableStateOf(value.isNotBlank() && presetOptions.none { it.equals(value, ignoreCase = true) })
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = fieldBg,
                border = BorderStroke(0.6.dp, c.subtleSeparator),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { expanded = true }
                    .testTag("${testTagPrefix}_dropdown")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(label, fontSize = 10.5.sp, color = c.textSecondary)
                        Text(
                            text = when {
                                customMode -> ManagedProject.CUSTOM_OPTION_LABEL
                                value.isNotBlank() -> value
                                else -> "Select $label"
                            },
                            fontSize = 13.5.sp,
                            fontWeight = if (value.isNotBlank() || customMode) FontWeight.Medium else FontWeight.Normal,
                            color = if (value.isNotBlank() || customMode) c.textPrimary else c.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        Icons.Default.KeyboardArrowDown,
                        contentDescription = "Select $label",
                        tint = c.textSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                containerColor = if (c.isDark && !c.isPencilArt) Color(0xFF12161C) else c.surface
            ) {
                options.forEach { option ->
                    val isSelected = if (option == ManagedProject.CUSTOM_OPTION_LABEL) {
                        customMode
                    } else {
                        !customMode && value.equals(option, ignoreCase = true)
                    }
                    DropdownMenuItem(
                        text = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = option,
                                    fontSize = 13.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (isSelected) c.accent else c.textPrimary
                                )
                                if (isSelected) {
                                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = c.accent, modifier = Modifier.size(15.dp))
                                }
                            }
                        },
                        onClick = {
                            expanded = false
                            if (option == ManagedProject.CUSTOM_OPTION_LABEL) {
                                customMode = true
                                if (presetOptions.any { it.equals(value, ignoreCase = true) }) {
                                    onValueChange("")
                                }
                            } else {
                                customMode = false
                                onValueChange(option)
                            }
                        }
                    )
                }
            }
        }

        if (customMode) {
            OutlinedTextField(
                value = value,
                onValueChange = onValueChange,
                label = { Text("Custom $label", fontSize = 12.sp) },
                singleLine = true,
                shape = RoundedCornerShape(8.dp),
                colors = ctecsBorderlessInputColors(containerColor = fieldBg, accentColor = c.accent),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("${testTagPrefix}_custom_input")
            )
        }
    }
}

/**
 * Reusable map preview modal for inspecting any uploaded/staged KMZ/KML alignment.
 */
@Composable
internal fun AlignmentMapPreviewDialog(
    routeData: RouteData,
    onDismiss: () -> Unit
) {
    val c = CtecsTheme.colors
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = if (c.isDark) Color(0xFF0A0D11) else c.background,
            border = BorderStroke(0.6.dp, c.subtleSeparator),
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
                .testTag("alignment_map_preview_dialog")
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(routeData.name, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${routeData.fileName} • ${routeData.markers.size} markers • ${routeData.alignments.size} alignment(s)", fontSize = 11.5.sp, color = c.textSecondary)
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "Close preview", tint = c.textPrimary)
                    }
                }
                ActiveRouteCard(
                    activeRoute = routeData,
                    onInspectMarkers = {}
                )
            }
        }
    }
}
