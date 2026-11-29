package com.example.ui.projects

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.LinearScale
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.RouteEntity
import com.example.model.ManagedProject
import com.example.model.ProjectCameraConfig
import com.example.model.ProjectProfile
import com.example.model.ProjectSortOrder
import com.example.ui.MainViewModel
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.ctecsBorderlessInputColors
import com.example.ui.theme.rememberDialogColors

/**
 * Top-level Centralized Project Management hub.
 * Always opens directly into [SmartProjectListScreen].
 * Navigates to [CreateProjectScreen] only when "+ Create New Project" is tapped,
 * or to [ProjectDashboardScreen] when a project row is clicked.
 */
@Composable
fun ProjectsHubScreen(
    viewModel: MainViewModel,
    onNavigateBack: () -> Unit,
    onNavigateToSurvey: () -> Unit,
    onNavigateToNotes: () -> Unit,
    onNavigateToPhotos: () -> Unit,
    modifier: Modifier = Modifier
) {
    val selectedProjectId by viewModel.selectedProjectDashboardId.collectAsStateWithLifecycle()
    val projects by viewModel.managedProjects.collectAsStateWithLifecycle()
    val showCreateProjectScreen by viewModel.isCreateProjectOpen.collectAsStateWithLifecycle()

    // Preserve Project List & Dashboard scroll positions and list filters across subpage transitions
    val projectListScrollState = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
    val dashboardScrollStates = remember { mutableStateMapOf<String, LazyListState>() }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var sortOrderName by rememberSaveable { mutableStateOf(ProjectSortOrder.ACTIVE_FIRST.name) }
    var showArchived by rememberSaveable { mutableStateOf(false) }

    val sortOrder = remember(sortOrderName) {
        runCatching { ProjectSortOrder.valueOf(sortOrderName) }.getOrDefault(ProjectSortOrder.ACTIVE_FIRST)
    }

    val selectedProject = remember(selectedProjectId, projects) {
        selectedProjectId?.let { id -> projects.firstOrNull { it.id == id } }
    }

    when {
        showCreateProjectScreen -> {
            CreateProjectScreen(
                viewModel = viewModel,
                onCancel = { viewModel.closeCreateProject() },
                onProjectCreated = {
                    viewModel.closeCreateProject()
                },
                modifier = modifier
            )
        }
        selectedProject != null -> {
            val dashboardListState = dashboardScrollStates.getOrPut(selectedProject.id) { LazyListState() }
            ProjectDashboardScreen(
                viewModel = viewModel,
                project = selectedProject,
                indexListState = dashboardListState,
                onNavigateBack = onNavigateBack,
                onNavigateToSurvey = onNavigateToSurvey,
                onNavigateToNotes = onNavigateToNotes,
                onNavigateToPhotos = onNavigateToPhotos,
                modifier = modifier
            )
        }
        else -> {
            SmartProjectListScreen(
                viewModel = viewModel,
                listState = projectListScrollState,
                searchQuery = searchQuery,
                onSearchQueryChange = { searchQuery = it },
                sortOrder = sortOrder,
                onSortOrderChange = { sortOrderName = it.name },
                showArchived = showArchived,
                onShowArchivedChange = { showArchived = it },
                onNavigateBack = onNavigateBack,
                onCreateNewProject = { viewModel.openCreateProject() },
                onOpenProject = { project -> viewModel.openProjectDashboard(project.id) },
                modifier = modifier
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartProjectListScreen(
    viewModel: MainViewModel,
    onNavigateBack: () -> Unit,
    onCreateNewProject: () -> Unit,
    onOpenProject: (ManagedProject) -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberSaveable(saver = LazyListState.Saver) { LazyListState() },
    searchQuery: String? = null,
    onSearchQueryChange: ((String) -> Unit)? = null,
    sortOrder: ProjectSortOrder? = null,
    onSortOrderChange: ((ProjectSortOrder) -> Unit)? = null,
    showArchived: Boolean? = null,
    onShowArchivedChange: ((Boolean) -> Unit)? = null
) {
    BackHandler(onBack = onNavigateBack)

    val c = CtecsTheme.colors
    val projects by viewModel.managedProjects.collectAsStateWithLifecycle()
    val activeProject by viewModel.activeManagedProject.collectAsStateWithLifecycle()
    val allRoutes by viewModel.allRoutes.collectAsStateWithLifecycle()

    var internalSearchQuery by remember { mutableStateOf("") }
    var internalSortOrder by remember { mutableStateOf(ProjectSortOrder.ACTIVE_FIRST) }
    var internalShowArchived by remember { mutableStateOf(false) }

    val activeSearchQuery = searchQuery ?: internalSearchQuery
    val updateSearchQuery: (String) -> Unit = onSearchQueryChange ?: { internalSearchQuery = it }
    val activeSortOrder = sortOrder ?: internalSortOrder
    val updateSortOrder: (ProjectSortOrder) -> Unit = onSortOrderChange ?: { internalSortOrder = it }
    val activeShowArchived = showArchived ?: internalShowArchived
    val updateShowArchived: (Boolean) -> Unit = onShowArchivedChange ?: { internalShowArchived = it }

    var projectToDelete by remember { mutableStateOf<ManagedProject?>(null) }
    var showTimestampMetadataPopup by remember { mutableStateOf(false) }

    val orderedProjects = remember(projects, activeSearchQuery, activeSortOrder, activeShowArchived) {
        viewModel.centralizedProjectRepository.getOrderedProjects(
            query = activeSearchQuery,
            sortOrder = activeSortOrder,
            includeArchived = activeShowArchived
        )
    }
    val archivedCount = remember(projects) { projects.count { it.isArchived } }
    val routesById = remember(allRoutes) { allRoutes.associateBy { it.id } }

    Scaffold(
        containerColor = c.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = "Projects",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = c.textPrimary
                        )
                        Text(
                            text = if (projects.isEmpty()) {
                                "No projects yet"
                            } else {
                                "${projects.count { !it.isArchived }} project(s) • Active project pinned first"
                            },
                            fontSize = 11.sp,
                            color = c.textSecondary
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("projects_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = c.textPrimary
                        )
                    }
                },
                actions = {
                    TimestampMetadataShortcutButton(
                        onClick = { showTimestampMetadataPopup = true },
                        modifier = Modifier.padding(end = 6.dp)
                    )
                    Button(
                        onClick = onCreateNewProject,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = c.accent,
                            contentColor = c.onAccent
                        ),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier
                            .padding(end = 10.dp)
                            .defaultMinSize(minHeight = 40.dp)
                            .testTag("add_project_button")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("New Project", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = c.background,
                    titleContentColor = c.textPrimary
                )
            )
        },
        modifier = modifier
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (projects.isNotEmpty()) {
                // Search bar & compact sort/archive strip
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = activeSearchQuery,
                        onValueChange = updateSearchQuery,
                        placeholder = {
                            Text(
                                "Search Project ID, name, stretch, work type...",
                                fontSize = 13.sp,
                                color = c.textMuted
                            )
                        },
                        leadingIcon = {
                            Icon(
                                Icons.Default.Search,
                                contentDescription = null,
                                tint = c.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        trailingIcon = {
                            if (activeSearchQuery.isNotEmpty()) {
                                IconButton(onClick = { updateSearchQuery("") }) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = "Clear search",
                                        tint = c.textSecondary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = ctecsBorderlessInputColors(containerColor = c.surface, accentColor = c.accent),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("project_search_input")
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ProjectSortOrder.entries.forEach { order ->
                            val selected = activeSortOrder == order
                            FilterChip(
                                selected = selected,
                                onClick = { updateSortOrder(order) },
                                label = {
                                    Text(
                                        order.label,
                                        fontSize = 11.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                    )
                                },
                                border = null,
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = c.accent.copy(alpha = 0.18f),
                                    selectedLabelColor = c.accent,
                                    containerColor = c.surface,
                                    labelColor = c.textSecondary
                                ),
                                modifier = Modifier.testTag("project_sort_${order.name.lowercase()}")
                            )
                        }
                        if (archivedCount > 0) {
                            FilterChip(
                                selected = activeShowArchived,
                                onClick = { updateShowArchived(!activeShowArchived) },
                                label = { Text("Archived ($archivedCount)", fontSize = 11.sp) },
                                border = null,
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = c.warning.copy(alpha = 0.18f),
                                    selectedLabelColor = c.warning,
                                    containerColor = c.surface,
                                    labelColor = c.textSecondary
                                ),
                                modifier = Modifier.testTag("project_toggle_archived")
                            )
                        }
                    }
                }
                HorizontalDivider(color = c.subtleSeparator)
            }

            if (orderedProjects.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.FolderOpen,
                            contentDescription = null,
                            tint = c.textMuted,
                            modifier = Modifier.size(44.dp)
                        )
                        Text(
                            text = if (activeSearchQuery.isBlank()) "No projects created yet" else "No projects match \"$activeSearchQuery\"",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = c.textPrimary
                        )
                        if (activeSearchQuery.isBlank()) {
                            Text(
                                text = "Create your first project to configure alignments, chainage calibration, camera stamping, and records.",
                                fontSize = 12.5.sp,
                                color = c.textSecondary
                            )
                            Button(
                                onClick = onCreateNewProject,
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("empty_create_project_button")
                            ) {
                                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Create New Project", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .testTag("smart_project_list"),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    itemsIndexed(orderedProjects, key = { _, p -> p.id }) { index, project ->
                        val primaryRoute = project.primaryRouteId?.let { routesById[it] }
                            ?: project.associatedRouteIds.firstOrNull()?.let { routesById[it] }

                        if (index > 0) {
                            HorizontalDivider(
                                color = c.subtleSeparator,
                                modifier = Modifier.padding(horizontal = 16.dp)
                            )
                        }

                        ProjectListRow(
                            project = project,
                            primaryRoute = primaryRoute,
                            onOpen = { onOpenProject(project) },
                            onActivate = { viewModel.activateManagedProject(project.id) },
                            onToggleArchive = { viewModel.archiveManagedProject(project.id, !project.isArchived) },
                            onDelete = { projectToDelete = project }
                        )
                    }
                }
            }
        }
    }

    projectToDelete?.let { target ->
        val dialogColors = rememberDialogColors()
        AlertDialog(
            onDismissRequest = { projectToDelete = null },
            shape = dialogColors.shape,
            containerColor = dialogColors.containerColor,
            tonalElevation = 0.dp,
            title = {
                Text("Delete Project?", fontWeight = FontWeight.Bold, color = dialogColors.titleColor)
            },
            text = {
                Text(
                    text = "Delete '${target.name}' (${target.projectCode.ifBlank { target.id }})? " +
                        if (target.isActive) "Another saved project will become active if available."
                        else "This removes the project and its exclusive alignment associations.",
                    color = dialogColors.textSecondaryColor,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteManagedProject(target.id)
                        projectToDelete = null
                    },
                    modifier = Modifier.testTag("confirm_delete_project_button")
                ) {
                    Text("Delete", color = c.error, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { projectToDelete = null }) {
                    Text("Cancel", color = dialogColors.textSecondaryColor)
                }
            }
        )
    }

    if (showTimestampMetadataPopup) {
        CameraTimestampMetadataPopup(
            activeProject = activeProject,
            onToggleProjectId = { checked ->
                viewModel.updateActiveProjectTimestampMetadataVisibility(showProjectId = checked)
            },
            onToggleWorkType = { checked ->
                viewModel.updateActiveProjectTimestampMetadataVisibility(showWorkType = checked)
            },
            onToggleStretchName = { checked ->
                viewModel.updateActiveProjectTimestampMetadataVisibility(showStretchName = checked)
            },
            onToggleNatureOfWork = { checked ->
                viewModel.updateActiveProjectTimestampMetadataVisibility(showNatureOfWork = checked)
            },
            onDismiss = { showTimestampMetadataPopup = false }
        )
    }
}

@Composable
private fun TimestampMetadataShortcutButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    val infiniteTransition = rememberInfiniteTransition(label = "timestamp_shortcut_anim")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "timestamp_shortcut_scale"
    )
    val glowAlpha by infiniteTransition.animateFloat(
        initialValue = 0.28f,
        targetValue = 0.65f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "timestamp_shortcut_glow"
    )

    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = c.accent.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, c.accent.copy(alpha = glowAlpha)),
        modifier = modifier
            .size(40.dp)
            .scale(pulseScale)
            .testTag("timestamp_metadata_shortcut_button")
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = Icons.Default.Schedule,
                contentDescription = "Timestamp Metadata",
                tint = c.accent,
                modifier = Modifier.size(19.dp)
            )
        }
    }
}

@Composable
private fun CameraTimestampMetadataPopup(
    activeProject: ManagedProject?,
    onToggleProjectId: (Boolean) -> Unit,
    onToggleWorkType: (Boolean) -> Unit,
    onToggleStretchName: (Boolean) -> Unit,
    onToggleNatureOfWork: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val c = CtecsTheme.colors
    val dialogColors = rememberDialogColors()
    val camCfg = activeProject?.cameraConfig ?: ProjectCameraConfig()
    val activeProjectId = activeProject?.projectCode?.ifBlank { activeProject.id }.orEmpty()
    val activeWorkType = activeProject?.workType?.ifBlank { activeProject.cameraConfig.defaultWorkType }.orEmpty()
    val shortWorkType = ManagedProject.shortWorkTypeTag(activeWorkType)
    val activeStretch = activeProject?.location.orEmpty()
    val shortNature = ManagedProject.shortNatureOfWorkTag(activeProject?.natureOfWork.orEmpty())

    val previewLine = remember(activeProject, camCfg) {
        val sampleProfile = (activeProject?.toProjectProfile() ?: ProjectProfile(
            projectId = "MH",
            workType = "MM",
            lane = "MCW",
            activity = "BC"
        )).let { p ->
            p.copy(
                lane = "MCW",
                activity = "BC",
                subActivity = ""
            )
        }
        sampleProfile.buildHighwayText(
            chainageFormatted = "168+100",
            includeProjectName = true,
            sideOverride = "RHS",
            useSideOverride = true,
            includeProjectId = camCfg.showTimestampProjectId,
            includeWorkType = camCfg.showTimestampWorkType,
            includeStretchName = camCfg.showTimestampStretchName,
            includeNatureOfWork = camCfg.showTimestampNatureOfWork
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = dialogColors.shape,
        containerColor = dialogColors.containerColor,
        tonalElevation = 0.dp,
        modifier = Modifier.testTag("timestamp_metadata_popup"),
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Camera Timestamp Metadata",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = dialogColors.titleColor
                )
                Text(
                    text = if (activeProject != null) {
                        "$activeProjectId • ${activeProject.name}"
                    } else {
                        "No Active Project selected"
                    },
                    fontSize = 11.5.sp,
                    color = c.accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = c.background,
                    border = BorderStroke(1.dp, c.subtleSeparator),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = previewLine,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        color = c.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                            .testTag("timestamp_metadata_preview_text")
                    )
                }

                TimestampMetadataToggleRow(
                    label = "Project ID",
                    valueText = activeProjectId.ifBlank { "Not set" },
                    checked = camCfg.showTimestampProjectId,
                    enabled = activeProject != null,
                    onCheckedChange = onToggleProjectId,
                    tag = "ts_meta_toggle_project_id"
                )
                TimestampMetadataToggleRow(
                    label = "Work Type (MM / RM)",
                    valueText = shortWorkType.ifBlank { "Not set" },
                    checked = camCfg.showTimestampWorkType,
                    enabled = activeProject != null,
                    onCheckedChange = onToggleWorkType,
                    tag = "ts_meta_toggle_work_type"
                )
                TimestampMetadataToggleRow(
                    label = "Stretch Name",
                    valueText = activeStretch.ifBlank { "Not set" },
                    checked = camCfg.showTimestampStretchName,
                    enabled = activeProject != null,
                    onCheckedChange = onToggleStretchName,
                    tag = "ts_meta_toggle_stretch_name"
                )
                TimestampMetadataToggleRow(
                    label = "Nature of Work (PMC)",
                    valueText = shortNature.ifBlank { "Not set" },
                    checked = camCfg.showTimestampNatureOfWork,
                    enabled = activeProject != null,
                    onCheckedChange = onToggleNatureOfWork,
                    tag = "ts_meta_toggle_nature_of_work"
                )

                Text(
                    text = if (activeProject != null) {
                        "Auto-saved for $activeProjectId • Hidden fields keep EXIF & records intact."
                    } else {
                        "Create or activate a project to customize its overlay fields."
                    },
                    fontSize = 10.5.sp,
                    color = dialogColors.textSecondaryColor
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("timestamp_metadata_popup_done")
            ) {
                Text("Done", color = c.accent, fontWeight = FontWeight.Bold)
            }
        }
    )
}

@Composable
private fun TimestampMetadataToggleRow(
    label: String,
    valueText: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String
) {
    val c = CtecsTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(horizontal = 4.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
                text = label,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (enabled) c.textPrimary else c.textMuted
            )
            Text(
                text = valueText,
                fontSize = 11.sp,
                color = c.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = c.onAccent,
                checkedTrackColor = c.accent
            ),
            modifier = Modifier.testTag(tag)
        )
    }
}

/**
 * Clean, borderless project list row showing all 6 required fields:
 * Project ID, Project Name, Stretch Name, Work Type, Nature of Work, Start–End Chainage.
 */
@Composable
private fun ProjectListRow(
    project: ManagedProject,
    primaryRoute: RouteEntity?,
    onOpen: () -> Unit,
    onActivate: () -> Unit,
    onToggleArchive: () -> Unit,
    onDelete: () -> Unit
) {
    val c = CtecsTheme.colors
    val rowBg = if (project.isActive) {
        c.accent.copy(alpha = if (c.isDark) 0.10f else 0.06f)
    } else {
        c.background
    }

    val displayProjectId = project.projectCode.ifBlank { project.id }
    val displayStretch = project.location.ifBlank { project.highwayName }
    val displayWorkType = project.workType.ifBlank { project.cameraConfig.defaultWorkType }
    val displayNature = project.natureOfWork
    val displayChainage = when {
        project.startChainage.isNotBlank() && project.endChainage.isNotBlank() ->
            "${project.startChainage} – ${project.endChainage}"
        project.startChainage.isNotBlank() -> "From ${project.startChainage}"
        project.endChainage.isNotBlank() -> "To ${project.endChainage}"
        else -> ""
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(rowBg)
            .clickable(onClick = onOpen)
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .testTag("project_card_${project.id}"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // Line 1: Project ID + Status Pill + Chevron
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
                if (project.isActive) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(c.success)
                    )
                }
                Text(
                    text = displayProjectId,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = c.accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = when {
                        project.isActive -> c.success.copy(alpha = 0.18f)
                        project.isArchived -> c.warning.copy(alpha = 0.16f)
                        else -> c.surface
                    }
                ) {
                    Text(
                        text = when {
                            project.isActive -> "ACTIVE"
                            project.isArchived -> "ARCHIVED"
                            else -> "INACTIVE"
                        },
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = when {
                            project.isActive -> c.success
                            project.isArchived -> c.warning
                            else -> c.textMuted
                        },
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = "Open project settings",
                tint = c.textMuted,
                modifier = Modifier.size(20.dp)
            )
        }

        // Line 2: Project Name
        Text(
            text = project.name,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
            color = c.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )

        // Line 3: Stretch Name
        if (displayStretch.isNotBlank()) {
            Text(
                text = displayStretch,
                fontSize = 13.sp,
                color = c.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        // Line 4: Work Type & Nature of Work
        val classificationLine = listOfNotNull(
            displayWorkType.takeIf { it.isNotBlank() },
            displayNature.takeIf { it.isNotBlank() }
        ).joinToString("  •  ")
        if (classificationLine.isNotBlank()) {
            Text(
                text = classificationLine,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = c.textPrimary.copy(alpha = 0.85f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        // Line 5: Start Chainage – End Chainage & KMZ alignment indicator
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (displayChainage.isNotBlank()) "Ch. $displayChainage" else "Chainage not set",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (displayChainage.isNotBlank()) c.textPrimary else c.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            if (primaryRoute != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.LinearScale,
                        contentDescription = null,
                        tint = c.success,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = "${project.associatedRouteIds.size} KMZ",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = c.success
                    )
                }
            }
        }

        // Line 6: Compact Action Strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!project.isActive) {
                    Button(
                        onClick = onActivate,
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = c.accent.copy(alpha = 0.16f),
                            contentColor = c.accent
                        ),
                        elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 36.dp)
                            .testTag("activate_project_${project.id}")
                    ) {
                        Icon(Icons.Default.RadioButtonUnchecked, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Set Active", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(vertical = 4.dp)
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = c.success, modifier = Modifier.size(15.dp))
                        Text("Active Project", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = c.success)
                    }
                }

                TextButton(
                    onClick = onOpen,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 36.dp)
                        .testTag("open_project_dashboard_${project.id}")
                ) {
                    Text("Details & Settings", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onToggleArchive,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("archive_project_${project.id}")
                ) {
                    Icon(
                        imageVector = if (project.isArchived) Icons.Default.Unarchive else Icons.Default.Archive,
                        contentDescription = if (project.isArchived) "Unarchive project" else "Archive project",
                        tint = c.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier
                        .size(40.dp)
                        .testTag("delete_project_${project.id}")
                ) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "Delete project",
                        tint = c.error.copy(alpha = 0.85f),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}
