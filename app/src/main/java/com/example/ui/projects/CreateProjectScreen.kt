package com.example.ui.projects

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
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
import com.example.ui.theme.ctecsBorderlessInputColors
import com.example.ui.theme.rememberDialogColors
import java.util.Locale

/**
 * Dedicated Create New Project flow (shown only when user selects "+ Create New Project").
 * Covers Sections A–F: Basic Details, Work Type, Nature of Work, Chainage Range,
 * Lane Configuration, and Project-Specific KMZ/KML Alignment management.
 */
@OptIn(ExperimentalMaterial3Api::class)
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

    // Section A: Basic Details (strictly empty — zero prefilled project data)
    var projectId by remember { mutableStateOf("") }
    var projectName by remember { mutableStateOf("") }
    var stretchName by remember { mutableStateOf("") }

    // Sections B, C, E: Dropdowns + custom input
    var workType by remember { mutableStateOf("") }
    var natureOfWork by remember { mutableStateOf("") }
    var laneConfig by remember { mutableStateOf("") }

    // Section D: Chainage Range
    var startChainage by remember { mutableStateOf("") }
    var endChainage by remember { mutableStateOf("") }

    // Section F: Staged KMZ/KML alignments
    val stagedRoutes = remember { mutableStateListOf<RouteData>() }
    val stagedUrls = remember { mutableStateListOf<String>() }
    var primaryRouteId by remember { mutableStateOf<String?>(null) }

    var showUrlDialog by remember { mutableStateOf(false) }
    var previewRoute by remember { mutableStateOf<RouteData?>(null) }
    var routeConfirmReplace by remember { mutableStateOf<RouteData?>(null) }
    var routePendingReplaceId by remember { mutableStateOf<String?>(null) }
    var routeConfirmRemove by remember { mutableStateOf<RouteData?>(null) }

    var activateImmediately by remember { mutableStateOf(true) }
    var formError by remember { mutableStateOf<String?>(null) }

    val cleanupAndCancel = {
        stagedRoutes.forEach { viewModel.deleteStagedAlignment(it.id) }
        stagedRoutes.clear()
        onCancel()
    }

    BackHandler(onBack = cleanupAndCancel)

    val handleImportUri: (Uri, String?) -> Unit = { uri, expectedExt ->
        val fileName = resolveFileName(context, uri)
        if (expectedExt != null && !fileName.lowercase(Locale.US).endsWith(".$expectedExt") &&
            !fileName.lowercase(Locale.US).endsWith(".kmz") && !fileName.lowercase(Locale.US).endsWith(".kml")
        ) {
            formError = "Please select a valid .kmz or .kml alignment file."
        } else {
            formError = null
            viewModel.stageAlignmentFromUri(uri, fileName) { result ->
                result.onSuccess { routeData ->
                    stagedRoutes.add(routeData)
                    if (primaryRouteId == null) primaryRouteId = routeData.id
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
                    if (idx >= 0) {
                        stagedRoutes[idx] = newRoute
                    } else {
                        stagedRoutes.add(newRoute)
                    }
                    if (primaryRouteId == oldId) primaryRouteId = newRoute.id
                    viewModel.deleteStagedAlignment(oldId)
                }
            }
        }
    }

    val idDuplicateError = remember(projectId) {
        val trimmed = projectId.trim()
        if (trimmed.isNotEmpty() && !viewModel.isProjectIdAvailable(trimmed)) {
            "Project ID '$trimmed' already exists. Enter a unique Project ID."
        } else {
            null
        }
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

    Scaffold(
        containerColor = c.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Create New Project", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = c.textPrimary)
                        Text("Configure project details & alignment", fontSize = 11.sp, color = c.textSecondary)
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = cleanupAndCancel,
                        modifier = Modifier.testTag("create_project_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = c.textPrimary)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = c.background)
            )
        },
        modifier = modifier.testTag("create_project_screen")
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // A. Basic Details
            SectionHeading("A. Basic Details")
            OutlinedTextField(
                value = projectId,
                onValueChange = { projectId = it; formError = null },
                label = { Text("Project ID *") },
                placeholder = { Text("Unique project identifier", color = c.textMuted) },
                isError = idDuplicateError != null,
                supportingText = idDuplicateError?.let { msg -> { Text(msg, color = c.error, fontSize = 11.sp) } },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = ctecsBorderlessInputColors(containerColor = c.surface, accentColor = c.accent),
                modifier = Modifier.fillMaxWidth().testTag("create_project_id_input")
            )
            OutlinedTextField(
                value = projectName,
                onValueChange = { projectName = it; formError = null },
                label = { Text("Project Name *") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = ctecsBorderlessInputColors(containerColor = c.surface, accentColor = c.accent),
                modifier = Modifier.fillMaxWidth().testTag("create_project_name_input")
            )
            OutlinedTextField(
                value = stretchName,
                onValueChange = { stretchName = it },
                label = { Text("Stretch Name") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = ctecsBorderlessInputColors(containerColor = c.surface, accentColor = c.accent),
                modifier = Modifier.fillMaxWidth().testTag("create_project_stretch_input")
            )

            HorizontalDivider(color = c.subtleSeparator)

            // B. Work Type
            SectionHeading("B. Work Type")
            ProjectDropdownWithCustom(
                label = "Work Type",
                options = ManagedProject.WORK_TYPE_OPTIONS,
                value = workType,
                onValueChange = { workType = it },
                testTagPrefix = "create_project_work_type"
            )

            // C. Nature of Work
            SectionHeading("C. Nature of Work")
            ProjectDropdownWithCustom(
                label = "Nature of Work",
                options = ManagedProject.NATURE_OF_WORK_OPTIONS,
                value = natureOfWork,
                onValueChange = { natureOfWork = it },
                testTagPrefix = "create_project_nature"
            )

            HorizontalDivider(color = c.subtleSeparator)

            // D. Chainage Range
            SectionHeading("D. Chainage Range")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = startChainage,
                    onValueChange = { startChainage = it; formError = null },
                    label = { Text("Start Chainage") },
                    placeholder = { Text("168+100", color = c.textMuted) },
                    isError = chainageRangeError != null,
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = ctecsBorderlessInputColors(containerColor = c.surface, accentColor = c.accent),
                    modifier = Modifier.weight(1f).testTag("create_project_start_ch_input")
                )
                OutlinedTextField(
                    value = endChainage,
                    onValueChange = { endChainage = it; formError = null },
                    label = { Text("End Chainage") },
                    placeholder = { Text("192+500", color = c.textMuted) },
                    isError = chainageRangeError != null,
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = ctecsBorderlessInputColors(containerColor = c.surface, accentColor = c.accent),
                    modifier = Modifier.weight(1f).testTag("create_project_end_ch_input")
                )
            }
            if (chainageRangeError != null) {
                Text(chainageRangeError, fontSize = 11.5.sp, color = c.error)
            } else if (calculatedLengthKm != null) {
                Text(
                    text = String.format(Locale.US, "Validated stretch length: %.3f km", calculatedLengthKm),
                    fontSize = 11.5.sp,
                    color = c.success
                )
            }

            HorizontalDivider(color = c.subtleSeparator)

            // E. Lane Configuration
            SectionHeading("E. Lane Configuration")
            ProjectDropdownWithCustom(
                label = "Lane Configuration",
                options = ManagedProject.LANE_CONFIGURATION_OPTIONS,
                value = laneConfig,
                onValueChange = { laneConfig = it },
                testTagPrefix = "create_project_lane"
            )

            HorizontalDivider(color = c.subtleSeparator)

            // F. Project Highway Alignment – KMZ/KML
            SectionHeading("F. Project Highway Alignment (KMZ / KML)")
            Text(
                text = "Upload one or more KMZ/KML alignment files or add a direct URL. Original files are preserved and linked to this Project ID.",
                fontSize = 12.sp,
                color = c.textSecondary
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = { kmzPicker.launch(arrayOf("*/*")) },
                    enabled = !isImporting,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("create_project_upload_kmz_button")
                ) {
                    Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("KMZ", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = { kmlPicker.launch(arrayOf("*/*")) },
                    enabled = !isImporting,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, c.accent.copy(alpha = 0.5f)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("create_project_upload_kml_button")
                ) {
                    Icon(Icons.Default.UploadFile, contentDescription = null, tint = c.accent, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("KML", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = c.accent)
                }
                OutlinedButton(
                    onClick = { showUrlDialog = true },
                    enabled = !isImporting,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, c.subtleSeparator),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f).defaultMinSize(minHeight = 48.dp).testTag("create_project_add_url_button")
                ) {
                    Icon(Icons.Default.Link, contentDescription = null, tint = c.textPrimary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("URL", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                }
            }

            if (isImporting) {
                LinearProgressIndicator(color = c.accent, modifier = Modifier.fillMaxWidth().height(3.dp))
            }
            importStatus?.let { Text(it, fontSize = 11.5.sp, color = c.success) }
            importError?.let { Text(it, fontSize = 11.5.sp, color = c.error) }

            if (stagedRoutes.isNotEmpty()) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    stagedRoutes.forEachIndexed { idx, route ->
                        val isPrimary = primaryRouteId == route.id || (primaryRouteId == null && idx == 0)
                        val chainageSummary = if (route.startChainage != null && route.endChainage != null) {
                            "${route.startChainage.format()} – ${route.endChainage.format()}"
                        } else {
                            "${route.alignments.size} polyline(s)"
                        }
                        if (idx > 0) HorizontalDivider(color = c.subtleSeparator)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 10.dp)
                                .testTag("staged_alignment_${route.id}"),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(route.fileName, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        text = "Validated • ${route.markers.size} markers • $chainageSummary",
                                        fontSize = 11.5.sp,
                                        color = c.success
                                    )
                                }
                                if (isPrimary) {
                                    Surface(shape = RoundedCornerShape(6.dp), color = c.success.copy(alpha = 0.16f)) {
                                        Text("PRIMARY", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = c.success, modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp))
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (!isPrimary) {
                                    TextButton(
                                        onClick = { primaryRouteId = route.id },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                    ) {
                                        Text("Set Primary", fontSize = 11.5.sp, fontWeight = FontWeight.Bold, color = c.accent)
                                    }
                                }
                                TextButton(
                                    onClick = { previewRoute = route },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Icon(Icons.Default.Map, contentDescription = null, tint = c.textPrimary, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Preview", fontSize = 11.5.sp, color = c.textPrimary)
                                }
                                TextButton(
                                    onClick = { routeConfirmReplace = route },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Icon(Icons.Default.SwapHoriz, contentDescription = null, tint = c.textPrimary, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Replace", fontSize = 11.5.sp, color = c.textPrimary)
                                }
                                Spacer(Modifier.weight(1f))
                                IconButton(
                                    onClick = { routeConfirmRemove = route },
                                    modifier = Modifier.size(40.dp)
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = "Remove alignment", tint = c.error, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = c.subtleSeparator)

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .clickable { activateImmediately = !activateImmediately }
            ) {
                Checkbox(checked = activateImmediately, onCheckedChange = { activateImmediately = it })
                Text("Set as Active Project immediately", fontSize = 13.sp, color = c.textPrimary)
            }

            formError?.let {
                Text(it, fontSize = 12.sp, color = c.error, fontWeight = FontWeight.Medium)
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
                            formError = "Project ID '$cleanId' already exists. Enter a unique Project ID."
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
                        onProjectCreated(created)
                    }
                },
                enabled = !isImporting,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("create_project_save_button")
            ) {
                Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Create Project", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            }
            Spacer(Modifier.height(24.dp))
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
                    if (primaryRouteId == target.id) {
                        primaryRouteId = stagedRoutes.firstOrNull()?.id
                    }
                    viewModel.deleteStagedAlignment(target.id)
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
private fun SectionHeading(title: String) {
    val c = CtecsTheme.colors
    Text(
        text = title,
        fontSize = 12.5.sp,
        fontWeight = FontWeight.Bold,
        color = c.accent,
        modifier = Modifier.padding(top = 2.dp)
    )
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
    val presetOptions = remember(options) { options.filter { it != ManagedProject.CUSTOM_OPTION_LABEL } }
    var expanded by remember { mutableStateOf(false) }
    var customMode by remember(value) {
        mutableStateOf(value.isNotBlank() && presetOptions.none { it.equals(value, ignoreCase = true) })
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = c.surface,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 52.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { expanded = true }
                    .testTag("${testTagPrefix}_dropdown")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(label, fontSize = 11.sp, color = c.textSecondary)
                        Text(
                            text = when {
                                customMode -> ManagedProject.CUSTOM_OPTION_LABEL
                                value.isNotBlank() -> value
                                else -> "Select $label"
                            },
                            fontSize = 14.sp,
                            fontWeight = if (value.isNotBlank() || customMode) FontWeight.Medium else FontWeight.Normal,
                            color = if (value.isNotBlank() || customMode) c.textPrimary else c.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Select $label", tint = c.textSecondary)
                }
            }

            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                containerColor = c.surface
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
                                    fontSize = 13.5.sp,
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
                label = { Text("Custom $label") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = ctecsBorderlessInputColors(containerColor = c.surface, accentColor = c.accent),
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
            shape = RoundedCornerShape(18.dp),
            color = c.background,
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
