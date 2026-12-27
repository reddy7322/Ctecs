package com.example.ui.projects

import android.net.Uri
import android.provider.OpenableColumns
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AltRoute
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Engineering
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.RouteEntity
import com.example.model.AlignmentDirectionConvention
import com.example.model.DirectionControlMode
import com.example.model.KmzManualCalibration
import com.example.model.ManagedProject
import com.example.model.MatchConfidence
import com.example.model.ProjectRouteRecord
import com.example.model.RouteData
import com.example.ui.MainViewModel
import com.example.ui.calibration.SmartAnimatedAlignmentTrack
import com.example.ui.components.SmartDirectionIndicatorBadge
import com.example.ui.dialogs.ChainageManagementDialog
import com.example.ui.dialogs.DeleteCalibrationConfirmDialog
import com.example.ui.dialogs.EditCalibrationReferenceDialog
import com.example.ui.dialogs.SmartCalibrationChainageListSection
import com.example.ui.dialogs.SmartCalibrationSuggestionCard
import com.example.ui.map.OfflineMapSyncStatusStrip
import com.example.ui.routes.ActiveRouteCard
import com.example.ui.routes.KmlUrlImportDialog
import com.example.ui.routes.MarkerInspectorDialog
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.ctecsBorderlessInputColors
import com.example.ui.theme.isAppDarkTheme
import com.example.ui.theme.rememberDialogColors
import java.io.File

// =========================================================================
// SECTION 1: PROJECT INFORMATION
// =========================================================================
@Composable
fun ProjectInformationSection(
    project: ManagedProject,
    onSave: (ManagedProject) -> Unit,
    isProjectIdAvailable: (String) -> Boolean = { true }
) {
    val c = CtecsTheme.colors
    var name by remember(project.id) { mutableStateOf(project.name) }
    var code by remember(project.id) { mutableStateOf(project.projectCode.ifBlank { project.id }) }
    var highway by remember(project.id) { mutableStateOf(project.highwayName) }
    var location by remember(project.id) { mutableStateOf(project.location) }
    var workType by remember(project.id) { mutableStateOf(project.workType.ifBlank { project.cameraConfig.defaultWorkType }) }
    var natureOfWork by remember(project.id) { mutableStateOf(project.natureOfWork) }
    var laneConfig by remember(project.id) { mutableStateOf(project.laneConfiguration) }
    var startCh by remember(project.id) { mutableStateOf(project.startChainage) }
    var endCh by remember(project.id) { mutableStateOf(project.endChainage) }
    var client by remember(project.id) { mutableStateOf(project.client) }
    var ie by remember(project.id) { mutableStateOf(project.independentEngineer) }
    var concessionaire by remember(project.id) { mutableStateOf(project.concessionaire) }
    var pm by remember(project.id) { mutableStateOf(project.projectManager) }
    var contractor by remember(project.id) { mutableStateOf(project.contractor) }
    var description by remember(project.id) { mutableStateOf(project.description) }
    var validationError by remember { mutableStateOf<String?>(null) }

    val idDuplicateError = remember(code, project.id) {
        val trimmed = code.trim()
        if (trimmed.isNotEmpty() && !isProjectIdAvailable(trimmed)) {
            "Project ID '$trimmed' is already used by another project."
        } else {
            null
        }
    }
    val chainageRangeError = remember(startCh, endCh) {
        ManagedProject.validateChainageRange(startCh, endCh)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        ProjectField("Project ID *", code, { code = it; validationError = null }, "project_info_code")
        idDuplicateError?.let { Text(it, fontSize = 11.5.sp, color = c.error) }
        ProjectField("Project Name *", name, { name = it; validationError = null }, "project_info_name")
        ProjectField("Stretch Name", location, { location = it }, "project_info_location")
        ProjectField("Highway Name / NH Number", highway, { highway = it }, "project_info_highway")

        ProjectDropdownWithCustom(
            label = "Work Type",
            options = ManagedProject.WORK_TYPE_OPTIONS,
            value = workType,
            onValueChange = { workType = it },
            testTagPrefix = "project_info_work_type"
        )
        ProjectDropdownWithCustom(
            label = "Nature of Work",
            options = ManagedProject.NATURE_OF_WORK_OPTIONS,
            value = natureOfWork,
            onValueChange = { natureOfWork = it },
            testTagPrefix = "project_info_nature"
        )
        ProjectDropdownWithCustom(
            label = "Lane Configuration",
            options = ManagedProject.LANE_CONFIGURATION_OPTIONS,
            value = laneConfig,
            onValueChange = { laneConfig = it },
            testTagPrefix = "project_info_lane"
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ProjectField("Start Chainage", startCh, { startCh = it; validationError = null }, "project_info_start_ch", Modifier.weight(1f))
            ProjectField("End Chainage", endCh, { endCh = it; validationError = null }, "project_info_end_ch", Modifier.weight(1f))
        }
        chainageRangeError?.let { Text(it, fontSize = 11.5.sp, color = c.error) }

        ProjectField("Client / Authority", client, { client = it }, "project_info_client")
        ProjectField("Independent Engineer (IE)", ie, { ie = it }, "project_info_ie")
        ProjectField("Concessionaire", concessionaire, { concessionaire = it }, "project_info_concessionaire")
        ProjectField("Project Manager", pm, { pm = it }, "project_info_pm")
        ProjectField("Contractor", contractor, { contractor = it }, "project_info_contractor")
        ProjectField("Project Description", description, { description = it }, "project_info_desc", singleLine = false)

        validationError?.let { Text(it, fontSize = 12.sp, color = c.error, fontWeight = FontWeight.Medium) }

        Spacer(Modifier.height(4.dp))
        Button(
            onClick = {
                val cleanName = name.trim()
                val cleanCode = code.trim()
                when {
                    cleanCode.isEmpty() -> {
                        validationError = "Project ID is required."
                        return@Button
                    }
                    idDuplicateError != null -> {
                        validationError = idDuplicateError
                        return@Button
                    }
                    cleanName.isEmpty() -> {
                        validationError = "Project Name is required."
                        return@Button
                    }
                    chainageRangeError != null -> {
                        validationError = chainageRangeError
                        return@Button
                    }
                }
                val cleanWorkType = workType.trim()
                onSave(
                    project.copy(
                        name = cleanName,
                        projectCode = cleanCode,
                        highwayName = highway.trim(),
                        location = location.trim(),
                        workType = cleanWorkType,
                        natureOfWork = natureOfWork.trim(),
                        laneConfiguration = laneConfig.trim(),
                        startChainage = startCh.trim(),
                        endChainage = endCh.trim(),
                        client = client.trim(),
                        independentEngineer = ie.trim(),
                        concessionaire = concessionaire.trim(),
                        projectManager = pm.trim(),
                        contractor = contractor.trim(),
                        description = description.trim(),
                        cameraConfig = project.cameraConfig.copy(defaultWorkType = cleanWorkType)
                    )
                )
            },
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .testTag("save_project_info_button")
        ) {
            Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Save Project Information", fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(16.dp))
    }
}

// =========================================================================
// SECTION 2: HIGHWAY ALIGNMENT SYSTEM (with Offline Corridor Map Cache)
// =========================================================================
@Composable
fun HighwayAlignmentSystemSection(
    viewModel: MainViewModel,
    project: ManagedProject,
    projectRoutes: List<RouteEntity>,
    onOpenCalibration: () -> Unit
) {
    val c = CtecsTheme.colors
    val activeRoute by viewModel.activeRouteData.collectAsStateWithLifecycle()
    val locationState by viewModel.locationState.collectAsStateWithLifecycle()
    val mapHeadingState by viewModel.mapHeadingState.collectAsStateWithLifecycle()
    val miniMapViewDistance by viewModel.miniMapViewDistancePreference.collectAsStateWithLifecycle()
    val offlineSyncState by viewModel.offlineMapSyncState.collectAsStateWithLifecycle()
    val offlineAutoPreload by viewModel.offlineMapAutoPreload.collectAsStateWithLifecycle()
    val offlineWifiOnly by viewModel.offlineMapWifiOnly.collectAsStateWithLifecycle()
    val selectedAlignmentId by viewModel.selectedAlignmentId.collectAsStateWithLifecycle()

    var showMarkerInspector by remember { mutableStateOf(false) }

    val displayedActiveRoute = if (project.isActive) activeRoute else null

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)
    ) {
        if (!project.isActive) {
            item {
                InactiveProjectBanner(
                    message = "Activate '${project.name}' to inspect live alignment preview and GPS projection.",
                    onActivate = { viewModel.activateManagedProject(project.id) }
                )
            }
        }

        item {
            ActiveRouteCard(
                activeRoute = displayedActiveRoute,
                liveLocation = locationState.point,
                liveBearing = mapHeadingState.headingDegrees ?: locationState.bearing,
                gpsAccuracy = locationState.accuracy,
                mapHeadingState = mapHeadingState,
                viewDistancePreference = miniMapViewDistance,
                speedMps = locationState.speed,
                offlineSyncState = offlineSyncState,
                onPauseOfflineSync = { viewModel.pauseOfflineMapSync() },
                onResumeOfflineSync = { viewModel.resumeOfflineMapSync() },
                onRetryOfflineSync = { viewModel.retryOfflineMapSync() },
                onInspectMarkers = { showMarkerInspector = true },
                onCalibrate = onOpenCalibration
            )
        }

        // Sub-alignment selector inside active KMZ
        if (displayedActiveRoute != null && displayedActiveRoute.alignments.size > 1) {
            item {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = c.surface),
                    border = BorderStroke(1.dp, c.subtleSeparator)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Sub-Alignments (${displayedActiveRoute.alignments.size})", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = c.textPrimary)
                        displayedActiveRoute.alignments.forEach { align ->
                            val isSelected = selectedAlignmentId == align.id || (selectedAlignmentId == null && displayedActiveRoute.activeAlignment?.id == align.id)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { viewModel.selectAlignment(align.id) }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(align.name, fontSize = 13.sp, fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium, color = if (isSelected) c.accent else c.textPrimary)
                                    Text("${align.points.size} vertices • ${align.carriagewayType} • ${align.direction}", fontSize = 11.sp, color = c.textSecondary)
                                }
                                Icon(
                                    imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                    contentDescription = null,
                                    tint = if (isSelected) c.accent else c.textMuted,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Associated Project Alignments Selector
        item {
            Text(
                text = "Project Alignments (${projectRoutes.size})",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = c.textPrimary
            )
        }

        if (projectRoutes.isEmpty()) {
            item {
                Text(
                    text = "No alignments attached to this project yet. Open KMZ / KML Management to upload or import a URL.",
                    fontSize = 12.5.sp,
                    color = c.textSecondary
                )
            }
        } else {
            items(projectRoutes, key = { it.id }) { route ->
                val isPrimary = project.primaryRouteId == route.id
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = c.surface),
                    border = BorderStroke(1.dp, if (isPrimary) c.accent else c.subtleSeparator),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(route.name, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = c.textPrimary)
                            Text("${route.fileName} • ${route.markerCount} markers", fontSize = 11.5.sp, color = c.textSecondary)
                        }
                        if (isPrimary) {
                            Surface(shape = RoundedCornerShape(8.dp), color = c.success.copy(alpha = 0.16f)) {
                                Text("PRIMARY", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = c.success, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                            }
                        } else {
                            TextButton(onClick = { viewModel.setPrimaryAlignmentForProject(project.id, route.id) }) {
                                Text("Set Primary", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = c.accent)
                            }
                        }
                    }
                }
            }
        }

        // Offline Corridor Map Cache (Migrated cleanly from Global Settings)
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = c.surface),
                border = BorderStroke(1.dp, c.subtleSeparator),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Offline Corridor Map Cache", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = c.textPrimary)
                    OfflineMapSyncStatusStrip(
                        syncState = offlineSyncState,
                        onPauseSync = { viewModel.pauseOfflineMapSync() },
                        onResumeSync = { viewModel.resumeOfflineMapSync() },
                        onRetrySync = { viewModel.retryOfflineMapSync() }
                    )
                    ProjectSwitchRow(
                        title = "Auto-Preload Active Alignment",
                        subtitle = "Cache corridor tiles when this project activates",
                        checked = offlineAutoPreload,
                        onCheckedChange = { viewModel.setOfflineMapAutoPreload(it) },
                        testTag = "project_offline_auto_preload"
                    )
                    ProjectSwitchRow(
                        title = "Download Over Wi-Fi Only",
                        subtitle = "Pause downloads on metered mobile networks",
                        checked = offlineWifiOnly,
                        onCheckedChange = { viewModel.setOfflineMapWifiOnly(it) },
                        testTag = "project_offline_wifi_only"
                    )
                    OutlinedButton(
                        onClick = { viewModel.clearInactiveOfflineMapCache() },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, c.subtleSeparator),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 44.dp)
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp), tint = c.textSecondary)
                        Spacer(Modifier.width(6.dp))
                        Text("Clear Inactive Project Map Cache", fontSize = 12.sp, color = c.textPrimary)
                    }
                }
            }
        }
    }

    if (showMarkerInspector && displayedActiveRoute != null) {
        MarkerInspectorDialog(
            routeData = displayedActiveRoute,
            onDismiss = { showMarkerInspector = false }
        )
    }
}

// =========================================================================
// SECTION 3: KMZ / KML MANAGEMENT
// =========================================================================
@Composable
fun KmzKmlManagementSection(
    viewModel: MainViewModel,
    project: ManagedProject,
    projectRoutes: List<RouteEntity>
) {
    val c = CtecsTheme.colors
    val context = LocalContext.current
    val isImporting by viewModel.isImportingRoute.collectAsStateWithLifecycle()
    val importStatus by viewModel.routeImportStatus.collectAsStateWithLifecycle()
    val importError by viewModel.routeImportError.collectAsStateWithLifecycle()

    var showUrlDialog by remember { mutableStateOf(false) }
    var routeConfirmReplace by remember { mutableStateOf<RouteEntity?>(null) }
    var routePendingReplace by remember { mutableStateOf<RouteEntity?>(null) }
    var routePendingDelete by remember { mutableStateOf<RouteEntity?>(null) }
    var previewRouteData by remember { mutableStateOf<RouteData?>(null) }

    val uploadLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val fileName = resolveFileName(context, uri)
            viewModel.importAlignmentForProject(project.id, uri, fileName)
        }
    }

    val replaceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        val target = routePendingReplace
        routePendingReplace = null
        if (uri != null && target != null) {
            val fileName = resolveFileName(context, uri)
            viewModel.replaceAlignmentForProject(project.id, target.id, uri, fileName)
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)
    ) {
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = c.surface),
                border = BorderStroke(1.dp, c.subtleSeparator)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Upload or Import KMZ / KML", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = c.textPrimary)
                    val calSnapshot = project.projectCalibration
                    val fileCount = projectRoutes.size
                    val calCount = calSnapshot?.totalValidCalibrationCount
                        ?: project.effectiveRuntimeCalibrations().size
                    val calStatus = calSnapshot?.status ?: com.example.model.ProjectCalibrationStatus.ACTIVE
                    val statusColor = when (calStatus) {
                        com.example.model.ProjectCalibrationStatus.ACTIVE -> c.success
                        com.example.model.ProjectCalibrationStatus.UPDATING -> c.accent
                        com.example.model.ProjectCalibrationStatus.CONFLICT -> c.error
                    }
                    Column(
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("project_calibration_summary")
                    ) {
                        Text(
                            text = "Project Calibration",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = c.textPrimary
                        )
                        Text(
                            text = "$fileCount ${if (fileCount == 1) "File" else "Files"} • $calCount ${if (calCount == 1) "Calibration" else "Calibrations"}",
                            fontSize = 12.sp,
                            color = c.textSecondary,
                            modifier = Modifier.testTag("project_calibration_counts")
                        )
                        Text(
                            text = "Status: ${calStatus.label}",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = statusColor,
                            modifier = Modifier.testTag("project_calibration_status")
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { uploadLauncher.launch(arrayOf("*/*")) },
                            enabled = !isImporting,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier
                                .weight(1.3f)
                                .height(46.dp)
                                .testTag("project_upload_kmz_button")
                        ) {
                            Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (isImporting) "Importing..." else "Upload KMZ / KML", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                        }
                        OutlinedButton(
                            onClick = { showUrlDialog = true },
                            enabled = !isImporting,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, c.subtleSeparator),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                                .testTag("project_import_url_button")
                        ) {
                            Icon(Icons.Default.Link, contentDescription = null, tint = c.accent, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("Import URL", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = c.textPrimary)
                        }
                    }

                    if (isImporting) {
                        LinearProgressIndicator(color = c.accent, modifier = Modifier.fillMaxWidth().height(3.dp))
                    }
                    importStatus?.let { Text(it, fontSize = 11.5.sp, color = c.success) }
                    importError?.let { Text(it, fontSize = 11.5.sp, color = c.error) }
                }
            }
        }

        item {
            Text("Attached Alignment Files (${projectRoutes.size})", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = c.textPrimary)
        }

        if (projectRoutes.isEmpty()) {
            item {
                Text("No KMZ/KML files uploaded for this project yet.", fontSize = 12.5.sp, color = c.textSecondary)
            }
        } else {
            items(projectRoutes, key = { it.id }) { route ->
                val isPrimary = project.primaryRouteId == route.id
                val fileExists = remember(route.localFilePath) { !route.localFilePath.isNullOrBlank() && File(route.localFilePath).exists() }
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = c.surface),
                    border = BorderStroke(1.dp, if (isPrimary) c.accent else c.subtleSeparator),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("project_kmz_item_${route.id}")
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(route.name, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = c.textPrimary)
                                Text(
                                    text = if (fileExists) {
                                        "${route.fileName} • ${route.markerCount} markers"
                                    } else {
                                        "${route.fileName} • Missing source file"
                                    },
                                    fontSize = 11.5.sp,
                                    color = if (fileExists) c.textSecondary else c.error
                                )
                            }
                            if (isPrimary) {
                                Surface(shape = RoundedCornerShape(8.dp), color = c.success.copy(alpha = 0.16f)) {
                                    Text("PRIMARY", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = c.success, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                                }
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (!isPrimary) {
                                TextButton(
                                    onClick = { viewModel.setPrimaryAlignmentForProject(project.id, route.id) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Text("Set Primary", fontSize = 11.5.sp, color = c.accent, fontWeight = FontWeight.Bold)
                                }
                            }
                            TextButton(
                                onClick = {
                                    viewModel.loadAlignmentPreview(route.id) { loaded ->
                                        if (loaded != null) previewRouteData = loaded
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                modifier = Modifier.testTag("preview_kmz_${route.id}")
                            ) {
                                Icon(Icons.Default.Map, contentDescription = null, modifier = Modifier.size(15.dp), tint = c.textPrimary)
                                Spacer(Modifier.width(4.dp))
                                Text("Preview", fontSize = 11.5.sp, color = c.textPrimary)
                            }
                            TextButton(
                                onClick = { routeConfirmReplace = route },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                modifier = Modifier.testTag("replace_kmz_${route.id}")
                            ) {
                                Icon(Icons.Default.SwapHoriz, contentDescription = null, modifier = Modifier.size(15.dp), tint = c.textPrimary)
                                Spacer(Modifier.width(4.dp))
                                Text("Replace", fontSize = 11.5.sp, color = c.textPrimary)
                            }
                            Spacer(Modifier.weight(1f))
                            IconButton(
                                onClick = { routePendingDelete = route },
                                modifier = Modifier.size(38.dp)
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "Remove alignment", tint = c.error, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }

        if (project.alignmentUrls.isNotEmpty()) {
            item {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = c.surface),
                    border = BorderStroke(1.dp, c.subtleSeparator)
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Recorded Alignment URLs", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = c.textPrimary)
                        project.alignmentUrls.forEach { url ->
                            Text(url, fontSize = 11.sp, color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }

    if (showUrlDialog) {
        KmlUrlImportDialog(
            onDismiss = { showUrlDialog = false },
            onImportUrl = { url -> viewModel.importAlignmentUrlForProject(project.id, url) }
        )
    }

    previewRouteData?.let { loaded ->
        AlignmentMapPreviewDialog(
            routeData = loaded,
            onDismiss = { previewRouteData = null }
        )
    }

    routeConfirmReplace?.let { target ->
        val dialogColors = rememberDialogColors()
        AlertDialog(
            onDismissRequest = { routeConfirmReplace = null },
            shape = dialogColors.shape,
            containerColor = dialogColors.containerColor,
            title = { Text("Replace Alignment File?", fontWeight = FontWeight.Bold, color = dialogColors.titleColor) },
            text = { Text("Replace '${target.fileName}' in '${project.name}' with another KMZ/KML file?", color = dialogColors.textSecondaryColor) },
            confirmButton = {
                TextButton(onClick = {
                    routePendingReplace = target
                    routeConfirmReplace = null
                    replaceLauncher.launch(arrayOf("*/*"))
                }) { Text("Choose File", color = c.accent, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { routeConfirmReplace = null }) { Text("Cancel", color = dialogColors.textSecondaryColor) }
            }
        )
    }

    routePendingDelete?.let { target ->
        val dialogColors = rememberDialogColors()
        AlertDialog(
            onDismissRequest = { routePendingDelete = null },
            shape = dialogColors.shape,
            containerColor = dialogColors.containerColor,
            title = { Text("Remove Alignment?", fontWeight = FontWeight.Bold, color = dialogColors.titleColor) },
            text = { Text("Remove '${target.name}' from '${project.name}'?", color = dialogColors.textSecondaryColor) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.removeAlignmentFromProject(project.id, target.id)
                    routePendingDelete = null
                }) { Text("Remove", color = c.error, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { routePendingDelete = null }) { Text("Cancel", color = dialogColors.textSecondaryColor) }
            }
        )
    }
}

// =========================================================================
// SECTION 4: CHAINAGE CORRECTION & CALIBRATION (Latest ±2 km Manual Engine)
// =========================================================================
@Composable
fun ProjectChainageCalibrationSection(
    viewModel: MainViewModel,
    project: ManagedProject
) {
    val c = CtecsTheme.colors
    val activeRoute by viewModel.activeRouteData.collectAsStateWithLifecycle()
    val locationState by viewModel.locationState.collectAsStateWithLifecycle()
    val matchResult by viewModel.liveMatchResult.collectAsStateWithLifecycle()
    val activeCalibration by viewModel.activeKmzCalibration.collectAsStateWithLifecycle()
    val liveRouteCalibrations by viewModel.routeKmzCalibrationsList.collectAsStateWithLifecycle()
    val calibrationSuggestion by viewModel.calibrationSuggestionState.collectAsStateWithLifecycle()

    var showCalibrationDialog by remember { mutableStateOf(false) }
    var recordBeingEdited by remember { mutableStateOf<KmzManualCalibration?>(null) }
    var recordBeingDeleted by remember { mutableStateOf<KmzManualCalibration?>(null) }

    val displayedCalibrations = if (project.isActive) {
        liveRouteCalibrations
    } else {
        project.calibrations.values.distinctBy { it.id }.sortedByDescending { it.updatedAtMs }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)
    ) {
        if (!project.isActive) {
            item {
                InactiveProjectBanner(
                    message = "Activate '${project.name}' to calibrate live against its selected alignment.",
                    onActivate = { viewModel.activateManagedProject(project.id) }
                )
            }
        } else if (activeRoute == null) {
            item {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = c.surface),
                    border = BorderStroke(1.dp, c.subtleSeparator)
                ) {
                    Text(
                        text = "No KMZ/KML alignment is loaded for '${project.name}'. Upload an alignment in KMZ / KML Management first.",
                        fontSize = 12.5.sp,
                        color = c.textSecondary,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }
        } else {
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = c.surface,
                    border = BorderStroke(1.dp, c.subtleSeparator),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.Map, contentDescription = null, tint = c.accent, modifier = Modifier.size(16.dp))
                        Text(
                            text = "${activeRoute!!.name} • ${activeRoute!!.activeAlignment?.name ?: "Primary Alignment"}",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = c.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            item {
                Button(
                    onClick = { showCalibrationDialog = true },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp)
                        .testTag("project_add_calibration_button")
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Add Reference Calibration (±2.5 km)", fontWeight = FontWeight.Bold)
                }
            }

            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = c.surface),
                    border = BorderStroke(1.dp, c.subtleSeparator),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("project_smart_calibration_hub_card")
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        SmartCalibrationSuggestionCard(
                            suggestion = calibrationSuggestion,
                            onQuickFillSuggestedReference = { showCalibrationDialog = true }
                        )

                        SmartAnimatedAlignmentTrack(
                            activeRoute = activeRoute,
                            effectiveAlignment = activeRoute?.activeAlignment,
                            matchResult = matchResult,
                            currentGpsPoint = locationState.point,
                            currentGpsAccuracy = locationState.accuracy,
                            speedMps = locationState.speed,
                            calibrations = displayedCalibrations,
                            activeCalibration = activeCalibration
                        )

                        SmartCalibrationChainageListSection(
                            calibrations = displayedCalibrations,
                            activeRoute = activeRoute,
                            activeAlignmentId = activeRoute?.activeAlignment?.id,
                            currentDistanceAlongMetres = matchResult.distanceAlongAlignmentMetres
                                .takeIf { matchResult.confidence != MatchConfidence.NO_MATCH },
                            activeCalibrationId = activeCalibration?.id,
                            onEditClick = { cal -> recordBeingEdited = cal },
                            onDeleteClick = { cal -> recordBeingDeleted = cal }
                        )
                    }
                }
            }
        }

        if (!project.isActive && displayedCalibrations.isNotEmpty()) {
            item {
                Text("Saved Calibration References (${displayedCalibrations.size})", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = c.textPrimary)
            }
            items(displayedCalibrations, key = { it.id }) { cal ->
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = c.surface),
                    border = BorderStroke(1.dp, c.subtleSeparator),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "Ref: ${cal.formattedManualReference}  (KMZ: ${cal.formattedOriginalKmz})",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = c.textPrimary
                        )
                        Text(
                            text = "Offset: ${cal.formattedOffset} • ±2.5 km coverage • GPS ±%.1fm".format(cal.gpsAccuracyAtCalibrationMetres),
                            fontSize = 11.5.sp,
                            color = c.textSecondary
                        )
                    }
                }
            }
        }
    }

    if (showCalibrationDialog && activeRoute != null && project.isActive) {
        ChainageManagementDialog(
            viewModel = viewModel,
            matchResult = matchResult,
            activeRoute = activeRoute,
            currentGpsPoint = locationState.point,
            currentGpsAccuracy = locationState.accuracy,
            activeCalibration = activeCalibration,
            onDismiss = { showCalibrationDialog = false }
        )
    }

    recordBeingEdited?.let { record ->
        EditCalibrationReferenceDialog(
            calibration = record,
            currentGpsPoint = locationState.point,
            currentGpsAccuracy = locationState.accuracy,
            liveOriginalKmzChainage = matchResult.rawUncorrectedChainage ?: matchResult.chainage,
            onSaveEdit = { newManualInput, newOrigInput, newGpsPt ->
                viewModel.editManualKmzCalibration(
                    calibrationId = record.id,
                    newManualReferenceInput = newManualInput,
                    newOriginalKmzInput = newOrigInput,
                    newGpsPointOverride = newGpsPt
                )
                recordBeingEdited = null
            },
            onDismiss = { recordBeingEdited = null }
        )
    }

    recordBeingDeleted?.let { record ->
        DeleteCalibrationConfirmDialog(
            calibration = record,
            onConfirmDelete = {
                viewModel.deleteManualKmzCalibration(record.id)
                recordBeingDeleted = null
            },
            onDismiss = { recordBeingDeleted = null }
        )
    }
}

// =========================================================================
// SECTION 5: ROUTES (Relocated & Scoped Strictly to Selected Project)
// =========================================================================
@Composable
fun ProjectRoutesSection(
    viewModel: MainViewModel,
    project: ManagedProject,
    projectKmzRoutes: List<RouteEntity>,
    onLaunchSurvey: () -> Unit
) {
    val c = CtecsTheme.colors
    val activeRoute by viewModel.activeRouteData.collectAsStateWithLifecycle()

    var showCreateEditRouteDialog by remember { mutableStateOf(false) }
    var editingRoute by remember { mutableStateOf<ProjectRouteRecord?>(null) }
    var routePendingDelete by remember { mutableStateOf<ProjectRouteRecord?>(null) }
    var showMarkerInspector by remember { mutableStateOf(false) }

    val kmzById = remember(projectKmzRoutes) { projectKmzRoutes.associateBy { it.id } }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .testTag("project_routes_section"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)
    ) {
        if (project.isActive && activeRoute != null) {
            item {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = c.surface,
                    border = BorderStroke(1.dp, c.subtleSeparator),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.Map, contentDescription = null, tint = c.accent, modifier = Modifier.size(17.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = activeRoute!!.name,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = c.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${activeRoute!!.markers.size} markers • ${activeRoute!!.activeAlignment?.name ?: "Primary Alignment"}",
                                fontSize = 11.sp,
                                color = c.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        TextButton(
                            onClick = { showMarkerInspector = true },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text("Markers", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.accent)
                        }
                    }
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        editingRoute = null
                        showCreateEditRouteDialog = true
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("add_project_route_button")
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Add Route", fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = onLaunchSurvey,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = c.accent.copy(alpha = 0.14f),
                        contentColor = c.accent
                    ),
                    elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("project_launch_survey_button")
                ) {
                    Icon(Icons.Default.Engineering, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Live Survey", fontWeight = FontWeight.Bold)
                }
            }
        }

        item {
            Text(
                text = "Project Routes & History (${project.savedRoutes.size})",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = c.textPrimary
            )
        }

        if (project.savedRoutes.isEmpty()) {
            item {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = c.surface),
                    border = BorderStroke(1.dp, c.subtleSeparator)
                ) {
                    Text(
                        text = "No saved routes for '${project.name}' yet. Tap 'Add Route' to define start/end points, chainage span, direction, and KMZ association.",
                        fontSize = 12.5.sp,
                        color = c.textSecondary,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }
        } else {
            items(project.savedRoutes, key = { it.id }) { routeRec ->
                val linkedKmz = routeRec.associatedKmzRouteId?.let { kmzById[it] }
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = c.surface),
                    border = BorderStroke(1.dp, c.subtleSeparator),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("project_route_card_${routeRec.id}")
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                                Icon(Icons.Default.AltRoute, contentDescription = null, tint = c.accent, modifier = Modifier.size(18.dp))
                                Text(routeRec.name, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = c.textPrimary)
                            }
                            Surface(shape = RoundedCornerShape(8.dp), color = c.accent.copy(alpha = 0.14f)) {
                                Text(routeRec.direction, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = c.accent, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
                            }
                        }
                        if (routeRec.startPointName.isNotBlank() || routeRec.endPointName.isNotBlank()) {
                            Text("${routeRec.startPointName.ifBlank { "Start" }} → ${routeRec.endPointName.ifBlank { "End" }}", fontSize = 12.sp, color = c.textSecondary)
                        }
                        if (routeRec.startChainage.isNotBlank() || routeRec.endChainage.isNotBlank()) {
                            Text("Chainage: ${routeRec.startChainage.ifBlank { "---" }} to ${routeRec.endChainage.ifBlank { "---" }}", fontSize = 12.sp, color = c.accent, fontWeight = FontWeight.SemiBold)
                        }
                        linkedKmz?.let {
                            Text("KMZ/KML: ${it.name}", fontSize = 11.5.sp, color = c.success)
                        }
                        if (routeRec.notes.isNotBlank()) {
                            Text(routeRec.notes, fontSize = 11.5.sp, color = c.textMuted)
                        }
                        Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                            if (linkedKmz != null && project.primaryRouteId != linkedKmz.id) {
                                TextButton(onClick = { viewModel.setPrimaryAlignmentForProject(project.id, linkedKmz.id) }) {
                                    Text("Use KMZ", fontSize = 11.5.sp, color = c.accent)
                                }
                            }
                            IconButton(onClick = {
                                editingRoute = routeRec
                                showCreateEditRouteDialog = true
                            }) {
                                Icon(Icons.Default.Edit, contentDescription = "Edit route", tint = c.textSecondary, modifier = Modifier.size(18.dp))
                            }
                            IconButton(onClick = { routePendingDelete = routeRec }) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete route", tint = c.error, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateEditRouteDialog) {
        ProjectRouteCreateEditDialog(
            project = project,
            existing = editingRoute,
            availableKmzRoutes = projectKmzRoutes,
            onDismiss = { showCreateEditRouteDialog = false },
            onSave = { rec ->
                viewModel.upsertProjectRoute(project.id, rec)
                showCreateEditRouteDialog = false
            }
        )
    }

    routePendingDelete?.let { target ->
        val dialogColors = rememberDialogColors()
        AlertDialog(
            onDismissRequest = { routePendingDelete = null },
            shape = dialogColors.shape,
            containerColor = dialogColors.containerColor,
            title = { Text("Delete Route?", fontWeight = FontWeight.Bold, color = dialogColors.titleColor) },
            text = { Text("Delete route '${target.name}' from '${project.name}'?", color = dialogColors.textSecondaryColor) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteProjectRoute(project.id, target.id)
                    routePendingDelete = null
                }) { Text("Delete", color = c.error, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { routePendingDelete = null }) { Text("Cancel", color = dialogColors.textSecondaryColor) }
            }
        )
    }

    if (showMarkerInspector && activeRoute != null) {
        MarkerInspectorDialog(routeData = activeRoute!!, onDismiss = { showMarkerInspector = false })
    }
}

@Composable
private fun ProjectRouteCreateEditDialog(
    project: ManagedProject,
    existing: ProjectRouteRecord?,
    availableKmzRoutes: List<RouteEntity>,
    onDismiss: () -> Unit,
    onSave: (ProjectRouteRecord) -> Unit
) {
    val c = CtecsTheme.colors
    val dialogColors = rememberDialogColors()
    var name by remember(existing) { mutableStateOf(existing?.name.orEmpty()) }
    var startPt by remember(existing) { mutableStateOf(existing?.startPointName.orEmpty()) }
    var endPt by remember(existing) { mutableStateOf(existing?.endPointName.orEmpty()) }
    var startCh by remember(existing) { mutableStateOf(existing?.startChainage ?: project.startChainage) }
    var endCh by remember(existing) { mutableStateOf(existing?.endChainage ?: project.endChainage) }
    var direction by remember(existing) { mutableStateOf(existing?.direction ?: "Increasing") }
    var selectedKmzId by remember(existing) { mutableStateOf(existing?.associatedKmzRouteId ?: project.primaryRouteId) }
    var notes by remember(existing) { mutableStateOf(existing?.notes.orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = dialogColors.shape,
        containerColor = dialogColors.containerColor,
        title = { Text(if (existing == null) "Add Project Route" else "Edit Project Route", fontWeight = FontWeight.Bold, color = dialogColors.titleColor) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ProjectField("Route Name *", name, { name = it }, "dialog_route_name_input")
                ProjectField("Start Point", startPt, { startPt = it }, "dialog_route_start_pt")
                ProjectField("End Point", endPt, { endPt = it }, "dialog_route_end_pt")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ProjectField("Start Ch.", startCh, { startCh = it }, "dialog_route_start_ch", Modifier.weight(1f))
                    ProjectField("End Ch.", endCh, { endCh = it }, "dialog_route_end_ch", Modifier.weight(1f))
                }
                Text("Direction", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ProjectRouteRecord.DIRECTION_PRESETS.forEach { preset ->
                        FilterChip(
                            selected = direction == preset,
                            onClick = { direction = preset },
                            label = { Text(preset, fontSize = 11.sp) },
                            border = null,
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = c.accent.copy(alpha = 0.18f),
                                selectedLabelColor = c.accent,
                                containerColor = c.secondarySurface,
                                labelColor = c.textSecondary
                            )
                        )
                    }
                }
                if (availableKmzRoutes.isNotEmpty()) {
                    Text("Associated KMZ/KML Alignment", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                    availableKmzRoutes.forEach { kmz ->
                        val selected = selectedKmzId == kmz.id
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { selectedKmzId = if (selected) null else kmz.id }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(kmz.name, fontSize = 12.sp, color = if (selected) c.accent else c.textPrimary, modifier = Modifier.weight(1f))
                            Icon(
                                imageVector = if (selected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                contentDescription = null,
                                tint = if (selected) c.accent else c.textMuted,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
                ProjectField("Notes", notes, { notes = it }, "dialog_route_notes", singleLine = false)
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cleanName = name.trim()
                    if (cleanName.isNotEmpty()) {
                        val rec = (existing ?: ProjectRouteRecord(projectId = project.id, name = cleanName)).copy(
                            projectId = project.id,
                            name = cleanName,
                            startPointName = startPt.trim(),
                            endPointName = endPt.trim(),
                            startChainage = startCh.trim(),
                            endChainage = endCh.trim(),
                            associatedKmzRouteId = selectedKmzId,
                            direction = direction,
                            notes = notes.trim()
                        )
                        onSave(rec)
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                modifier = Modifier.testTag("dialog_save_route_button")
            ) { Text("Save", fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = dialogColors.textSecondaryColor) }
        }
    )
}

// =========================================================================
// SECTION 6: GPS & DIRECTION (Project-Scoped, Relocated from Main Settings)
// =========================================================================
@Composable
fun ProjectGpsDirectionSection(
    viewModel: MainViewModel,
    project: ManagedProject
) {
    val c = CtecsTheme.colors
    val isDark = isAppDarkTheme()
    val smartDirectionState by viewModel.smartDirectionState.collectAsStateWithLifecycle()
    val cfg = project.gpsDirectionConfig

    fun saveGpsConfig(updatedCfg: com.example.model.ProjectGpsDirectionConfig) {
        viewModel.updateManagedProject(project.copy(gpsDirectionConfig = updatedCfg), silent = true)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = c.surface),
            border = BorderStroke(1.dp, c.subtleSeparator)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Project GPS & Alignment Matching", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = c.textPrimary)

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("GPS Accuracy Threshold", fontSize = 12.5.sp, color = c.textPrimary)
                    Text("±${cfg.gpsAccuracyThresholdMeters.toInt()}m", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = c.accent)
                }
                Slider(
                    value = cfg.gpsAccuracyThresholdMeters,
                    onValueChange = { saveGpsConfig(cfg.copy(gpsAccuracyThresholdMeters = it)) },
                    valueRange = 5f..50f,
                    colors = SliderDefaults.colors(thumbColor = c.accent, activeTrackColor = c.accent)
                )

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Route Alignment Search Radius", fontSize = 12.5.sp, color = c.textPrimary)
                    Text("${cfg.routeMatchingRadiusMeters.toInt()}m", fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = c.accent)
                }
                Slider(
                    value = cfg.routeMatchingRadiusMeters.toFloat(),
                    onValueChange = { saveGpsConfig(cfg.copy(routeMatchingRadiusMeters = it.toDouble())) },
                    valueRange = 20f..300f,
                    colors = SliderDefaults.colors(thumbColor = c.accent, activeTrackColor = c.accent)
                )
            }
        }

        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = c.surface),
            border = BorderStroke(1.dp, c.subtleSeparator)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("LHS/RHS Direction", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = c.textPrimary)
                        Text(
                            text = if (project.isActive) smartDirectionState.detailReason else "Applies automatically when '${project.name}' is active",
                            fontSize = 11.5.sp,
                            color = c.textSecondary
                        )
                    }
                    if (project.isActive) {
                        Spacer(Modifier.width(8.dp))
                        SmartDirectionIndicatorBadge(
                            directionState = smartDirectionState,
                            isDark = isDark,
                            isCompact = true,
                            testTagName = "project_smart_direction_status_badge"
                        )
                    }
                }

                Text("Direction Control Mode", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                val isAuto = cfg.directionControlMode == DirectionControlMode.AUTO
                val manualSide = if (!isAuto) cfg.manualSide.uppercase() else ""

                val row1 = listOf(
                    Triple("Auto (KMZ)", isAuto, "project_dir_auto") to { saveGpsConfig(cfg.copy(directionControlMode = DirectionControlMode.AUTO)) },
                    Triple("LHS", manualSide == "LHS", "project_dir_lhs") to { saveGpsConfig(cfg.copy(directionControlMode = DirectionControlMode.MANUAL_OVERRIDE, manualSide = "LHS")) },
                    Triple("RHS", manualSide == "RHS", "project_dir_rhs") to { saveGpsConfig(cfg.copy(directionControlMode = DirectionControlMode.MANUAL_OVERRIDE, manualSide = "RHS")) }
                )
                val row2 = listOf(
                    Triple("BOTH", manualSide == "BHS" || manualSide == "BOTH", "project_dir_both") to { saveGpsConfig(cfg.copy(directionControlMode = DirectionControlMode.MANUAL_OVERRIDE, manualSide = "BHS")) },
                    Triple("MEDIAN", manualSide == "MEDIAN", "project_dir_median") to { saveGpsConfig(cfg.copy(directionControlMode = DirectionControlMode.MANUAL_OVERRIDE, manualSide = "MEDIAN")) },
                    Triple("NONE", manualSide == "NONE", "project_dir_none") to { saveGpsConfig(cfg.copy(directionControlMode = DirectionControlMode.MANUAL_OVERRIDE, manualSide = "NONE")) }
                )
                listOf(row1, row2).forEach { rowItems ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        rowItems.forEach { (meta, action) ->
                            val (label, selected, tag) = meta
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) c.accent.copy(alpha = 0.18f) else c.secondarySurface,
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 40.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { action() }
                                    .testTag(tag)
                            ) {
                                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(6.dp)) {
                                    Text(label, fontSize = 11.5.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, color = if (selected) c.accent else c.textPrimary)
                                }
                            }
                        }
                    }
                }

                Text("Alignment Chainage Convention", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        "Auto (KMZ)" to AlignmentDirectionConvention.AUTO_FROM_ALIGNMENT,
                        "Inc = LHS" to AlignmentDirectionConvention.INCREASING_IS_LHS,
                        "Inc = RHS" to AlignmentDirectionConvention.INCREASING_IS_RHS
                    ).forEach { (label, conv) ->
                        val selected = cfg.alignmentDirectionConvention == conv
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) c.accent.copy(alpha = 0.18f) else c.secondarySurface,
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 40.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { saveGpsConfig(cfg.copy(alignmentDirectionConvention = conv)) }
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(6.dp)) {
                                Text(label, fontSize = 11.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, color = if (selected) c.accent else c.textPrimary)
                            }
                        }
                    }
                }
            }
        }
    }
}

// =========================================================================
// SHARED INTERNAL HELPERS FOR PROJECT SECTIONS
// =========================================================================
@Composable
internal fun ProjectField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    testTag: String,
    modifier: Modifier = Modifier.fillMaxWidth(),
    singleLine: Boolean = true
) {
    val c = CtecsTheme.colors
    val fieldBg = if (c.isDark) androidx.compose.ui.graphics.Color(0xFF0E1217) else c.surface
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, fontSize = 12.sp) },
        singleLine = singleLine,
        maxLines = if (singleLine) 1 else 4,
        shape = RoundedCornerShape(8.dp),
        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.5.sp, color = c.textPrimary),
        colors = ctecsBorderlessInputColors(containerColor = fieldBg, accentColor = c.accent),
        modifier = modifier.testTag(testTag)
    )
}

@Composable
internal fun ProjectSwitchRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    val c = CtecsTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp)
            .testTag(testTag),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, fontSize = 10.5.sp, color = c.textSecondary)
            }
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
internal fun InactiveProjectBanner(
    message: String,
    onActivate: () -> Unit
) {
    val c = CtecsTheme.colors
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = c.warning.copy(alpha = 0.14f)),
        border = BorderStroke(1.dp, c.warning.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(message, fontSize = 12.sp, color = c.textPrimary, modifier = Modifier.weight(1f))
            Button(
                onClick = onActivate,
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                modifier = Modifier.defaultMinSize(minHeight = 36.dp)
            ) {
                Text("Activate", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

internal fun resolveFileName(context: android.content.Context, uri: Uri): String {
    var name: String? = null
    runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) {
                name = cursor.getString(idx)
            }
        }
    }
    return name ?: uri.lastPathSegment?.substringAfterLast('/') ?: "alignment.kmz"
}
