package com.example.ui.projects

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.LinearScale
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.RouteEntity
import com.example.model.ManagedProject
import com.example.model.ProjectSortOrder
import com.example.ui.MainViewModel
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.ctecsBorderlessInputColors
import com.example.ui.theme.rememberDialogColors

/**
 * Top-level Centralized Project Management hub.
 * Always opens directly into [SmartProjectListScreen].
 * Navigates to [CreateProjectScreen] only when "+ New Project" is tapped,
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
    val pendingDraft by viewModel.createProjectDraft.collectAsStateWithLifecycle()
    var showCreateProjectScreen by remember { mutableStateOf(pendingDraft?.isReopenRequested == true) }

    LaunchedEffect(pendingDraft?.isReopenRequested) {
        if (pendingDraft?.isReopenRequested == true) {
            showCreateProjectScreen = true
            viewModel.consumeCreateProjectReopenRequest()
        }
    }

    val selectedProject = remember(selectedProjectId, projects) {
        selectedProjectId?.let { id -> projects.firstOrNull { it.id == id } }
    }

    when {
        showCreateProjectScreen -> {
            CreateProjectScreen(
                viewModel = viewModel,
                onCancel = {
                    viewModel.clearCreateProjectDraft()
                    showCreateProjectScreen = false
                },
                onProjectCreated = {
                    viewModel.clearCreateProjectDraft()
                    showCreateProjectScreen = false
                },
                modifier = modifier
            )
        }
        selectedProject != null -> {
            ProjectDashboardScreen(
                viewModel = viewModel,
                project = selectedProject,
                onNavigateBackToList = { viewModel.closeProjectDashboard() },
                onNavigateToSurvey = onNavigateToSurvey,
                onNavigateToNotes = onNavigateToNotes,
                onNavigateToPhotos = onNavigateToPhotos,
                modifier = modifier
            )
        }
        else -> {
            SmartProjectListScreen(
                viewModel = viewModel,
                onNavigateBack = onNavigateBack,
                onCreateNewProject = { showCreateProjectScreen = true },
                onOpenProject = { project -> viewModel.openProjectDashboard(project.id) },
                modifier = modifier
            )
        }
    }
}

@Composable
fun SmartProjectListScreen(
    viewModel: MainViewModel,
    onNavigateBack: () -> Unit,
    onCreateNewProject: () -> Unit,
    onOpenProject: (ManagedProject) -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onNavigateBack)

    val c = CtecsTheme.colors
    val screenBg = if (c.isDark) Color(0xFF000000) else c.background
    val headerBg = if (c.isDark) Color(0xFF05070A) else c.background
    val surfaceBg = if (c.isDark) Color(0xFF0E1217) else c.surface

    val projects by viewModel.managedProjects.collectAsStateWithLifecycle()
    val allRoutes by viewModel.allRoutes.collectAsStateWithLifecycle()

    var searchQuery by remember { mutableStateOf("") }
    var sortOrder by remember { mutableStateOf(ProjectSortOrder.ACTIVE_FIRST) }
    var showArchived by remember { mutableStateOf(false) }
    var projectToDelete by remember { mutableStateOf<ManagedProject?>(null) }
    var pendingExportProjectId by remember { mutableStateOf<String?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri: Uri? ->
        val projectId = pendingExportProjectId
        pendingExportProjectId = null
        if (uri != null && projectId != null) {
            viewModel.exportManagedProjectToUri(projectId, uri)
        }
    }

    val orderedProjects = remember(projects, searchQuery, sortOrder, showArchived) {
        viewModel.centralizedProjectRepository.getOrderedProjects(
            query = searchQuery,
            sortOrder = sortOrder,
            includeArchived = showArchived
        )
    }
    val archivedCount = remember(projects) { projects.count { it.isArchived } }
    val activeCount = remember(projects) { projects.count { !it.isArchived } }
    val routesById = remember(allRoutes) { allRoutes.associateBy { it.id } }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(screenBg)
    ) {
        // Ultra-compact fixed header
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
                        .padding(start = 4.dp, end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier.testTag("projects_back_button")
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
                            text = "Projects",
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = c.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (projects.isEmpty()) {
                                "No projects yet"
                            } else {
                                "$activeCount project(s) · Active first"
                            },
                            fontSize = 11.sp,
                            color = c.textSecondary,
                            maxLines = 1
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = c.accent,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onCreateNewProject)
                            .testTag("add_project_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = "New Project",
                                tint = c.onAccent,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = "New Project",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = c.onAccent,
                                maxLines = 1
                            )
                        }
                    }
                }
                HorizontalDivider(thickness = 0.5.dp, color = c.subtleSeparator)
            }
        }

        if (projects.isNotEmpty()) {
            // Compact search input & horizontal sort strip
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(screenBg)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = {
                        Text(
                            "Search projects...",
                            fontSize = 12.5.sp,
                            color = c.textMuted
                        )
                    },
                    leadingIcon = {
                        Icon(
                            Icons.Default.Search,
                            contentDescription = null,
                            tint = c.textSecondary,
                            modifier = Modifier.size(17.dp)
                        )
                    },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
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
                    shape = RoundedCornerShape(8.dp),
                    textStyle = TextStyle(fontSize = 13.sp, color = c.textPrimary),
                    colors = ctecsBorderlessInputColors(containerColor = surfaceBg, accentColor = c.accent),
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
                        val selected = sortOrder == order
                        CompactSortPill(
                            label = order.label,
                            selected = selected,
                            selectedColor = c.accent,
                            surfaceBg = surfaceBg,
                            onClick = { sortOrder = order },
                            testTag = "project_sort_${order.name.lowercase()}"
                        )
                    }
                    if (archivedCount > 0) {
                        CompactSortPill(
                            label = "Archived ($archivedCount)",
                            selected = showArchived,
                            selectedColor = c.warning,
                            surfaceBg = surfaceBg,
                            onClick = { showArchived = !showArchived },
                            testTag = "project_toggle_archived"
                        )
                    }
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = c.subtleSeparator)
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
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.FolderOpen,
                        contentDescription = null,
                        tint = c.textMuted,
                        modifier = Modifier.size(40.dp)
                    )
                    Text(
                        text = if (searchQuery.isBlank()) "No projects yet" else "No matches for \"$searchQuery\"",
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = c.textPrimary
                    )
                    if (searchQuery.isBlank()) {
                        Text(
                            text = "Create a project to manage alignments, calibration, camera settings, and records.",
                            fontSize = 12.sp,
                            color = c.textSecondary
                        )
                        Button(
                            onClick = onCreateNewProject,
                            shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("empty_create_project_button")
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Create New Project", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        } else {
            LazyColumn(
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
                            thickness = 0.5.dp,
                            color = c.subtleSeparator,
                            modifier = Modifier.padding(horizontal = 14.dp)
                        )
                    }

                    ProjectListRow(
                        project = project,
                        primaryRoute = primaryRoute,
                        screenBg = screenBg,
                        surfaceBg = surfaceBg,
                        onOpen = { onOpenProject(project) },
                        onActivate = { viewModel.activateManagedProject(project.id) },
                        onExport = {
                            pendingExportProjectId = project.id
                            val fileName = viewModel.projectPackageBackupManager.buildDefaultExportFileName(project)
                            exportLauncher.launch(fileName)
                        },
                        onToggleArchive = { viewModel.archiveManagedProject(project.id, !project.isArchived) },
                        onDelete = { projectToDelete = project }
                    )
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
}

@Composable
private fun CompactSortPill(
    label: String,
    selected: Boolean,
    selectedColor: Color,
    surfaceBg: Color,
    onClick: () -> Unit,
    testTag: String
) {
    val c = CtecsTheme.colors
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = if (selected) selectedColor.copy(alpha = 0.16f) else surfaceBg,
        border = BorderStroke(
            width = 0.6.dp,
            color = if (selected) selectedColor.copy(alpha = 0.55f) else c.subtleSeparator
        ),
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) selectedColor else c.textSecondary,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}

/**
 * Ultra-compact, pure-black minimalist project row (~110–138dp).
 * Displays status dot, Project ID, Active badge, nav arrow, project name,
 * work type · nature of work, stretch, chainage range, KMZ count, and compact actions.
 */
@Composable
private fun ProjectListRow(
    project: ManagedProject,
    primaryRoute: RouteEntity?,
    screenBg: Color,
    surfaceBg: Color,
    onOpen: () -> Unit,
    onActivate: () -> Unit,
    onExport: () -> Unit,
    onToggleArchive: () -> Unit,
    onDelete: () -> Unit
) {
    val c = CtecsTheme.colors
    val rowBg = if (project.isActive) {
        c.accent.copy(alpha = if (c.isDark) 0.08f else 0.05f)
    } else {
        screenBg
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
    val classificationLine = listOfNotNull(
        displayWorkType.takeIf { it.isNotBlank() },
        displayNature.takeIf { it.isNotBlank() },
        displayStretch.takeIf { it.isNotBlank() }
    ).joinToString(" · ")

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(rowBg)
            .clickable(onClick = onOpen)
            .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 4.dp)
            .testTag("project_card_${project.id}"),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        // Top row: status dot, Project ID, badge, nav chevron
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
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
                        .background(
                            when {
                                project.isActive -> c.success
                                project.isArchived -> c.warning
                                else -> c.textMuted.copy(alpha = 0.55f)
                            }
                        )
                )
                Text(
                    text = displayProjectId,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = c.accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = when {
                        project.isActive -> c.success.copy(alpha = 0.16f)
                        project.isArchived -> c.warning.copy(alpha = 0.14f)
                        else -> surfaceBg
                    }
                ) {
                    Text(
                        text = when {
                            project.isActive -> "ACTIVE"
                            project.isArchived -> "ARCHIVED"
                            else -> "INACTIVE"
                        },
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = when {
                            project.isActive -> c.success
                            project.isArchived -> c.warning
                            else -> c.textMuted
                        },
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp)
                    )
                }
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = "Open project",
                tint = c.textMuted,
                modifier = Modifier.size(18.dp)
            )
        }

        // Middle: Project Name + Work type · Nature of Work · Stretch
        Text(
            text = project.name,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = c.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(end = 10.dp)
        )
        if (classificationLine.isNotBlank()) {
            Text(
                text = classificationLine,
                fontSize = 11.5.sp,
                color = c.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = 10.dp)
            )
        }

        // Metadata line: chainage range & KMZ count
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(end = 10.dp, top = 1.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (displayChainage.isNotBlank()) "Ch. $displayChainage" else "Chainage not set",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                color = if (displayChainage.isNotBlank()) c.textPrimary.copy(alpha = 0.9f) else c.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            val kmzCount = project.associatedRouteIds.size
            if (primaryRoute != null || kmzCount > 0) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.LinearScale,
                        contentDescription = null,
                        tint = c.success,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = "$kmzCount KMZ",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = c.success
                    )
                }
            }
        }

        // Bottom: Compact actions row (48.dp touch targets preserved on all clickables)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (!project.isActive) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = c.accent.copy(alpha = 0.14f),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(onClick = onActivate)
                            .testTag("activate_project_${project.id}")
                    ) {
                        Text(
                            text = "Set Active",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = c.accent,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                        )
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier.padding(end = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = c.success,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "Active",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = c.success
                        )
                    }
                }

                TextButton(
                    onClick = onOpen,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("open_project_dashboard_${project.id}")
                ) {
                    Text(
                        text = "Details",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = c.textPrimary
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onExport,
                    modifier = Modifier.testTag("export_project_${project.id}")
                ) {
                    Icon(
                        imageVector = Icons.Default.Download,
                        contentDescription = "Export project backup",
                        tint = c.accent,
                        modifier = Modifier.size(17.dp)
                    )
                }
                IconButton(
                    onClick = onToggleArchive,
                    modifier = Modifier.testTag("archive_project_${project.id}")
                ) {
                    Icon(
                        imageVector = if (project.isArchived) Icons.Default.Unarchive else Icons.Default.Archive,
                        contentDescription = if (project.isArchived) "Unarchive project" else "Archive project",
                        tint = c.textSecondary,
                        modifier = Modifier.size(17.dp)
                    )
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.testTag("delete_project_${project.id}")
                ) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "Delete project",
                        tint = c.error.copy(alpha = 0.85f),
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
        }
    }
}
