package com.example.ui.projects

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.LinearScale
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Top-level Centralized Project Management hub.
 * Displays [SmartProjectListScreen] or [ProjectDashboardScreen] when a project is selected.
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
    val selectedProject = remember(selectedProjectId, projects) {
        selectedProjectId?.let { id -> projects.firstOrNull { it.id == id } }
    }

    if (selectedProject != null) {
        ProjectDashboardScreen(
            viewModel = viewModel,
            project = selectedProject,
            onNavigateBackToList = { viewModel.closeProjectDashboard() },
            onNavigateToSurvey = onNavigateToSurvey,
            onNavigateToNotes = onNavigateToNotes,
            onNavigateToPhotos = onNavigateToPhotos,
            modifier = modifier
        )
    } else {
        SmartProjectListScreen(
            viewModel = viewModel,
            onNavigateBack = onNavigateBack,
            onOpenProject = { project -> viewModel.openProjectDashboard(project.id) },
            modifier = modifier
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartProjectListScreen(
    viewModel: MainViewModel,
    onNavigateBack: () -> Unit,
    onOpenProject: (ManagedProject) -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onNavigateBack)

    val c = CtecsTheme.colors
    val projects by viewModel.managedProjects.collectAsStateWithLifecycle()
    val allRoutes by viewModel.allRoutes.collectAsStateWithLifecycle()

    var searchQuery by remember { mutableStateOf("") }
    var sortOrder by remember { mutableStateOf(ProjectSortOrder.ACTIVE_FIRST) }
    var showArchived by remember { mutableStateOf(false) }

    var showCreateEditDialog by remember { mutableStateOf(false) }
    var projectBeingEdited by remember { mutableStateOf<ManagedProject?>(null) }
    var projectToDelete by remember { mutableStateOf<ManagedProject?>(null) }

    val orderedProjects = remember(projects, searchQuery, sortOrder, showArchived) {
        viewModel.centralizedProjectRepository.getOrderedProjects(
            query = searchQuery,
            sortOrder = sortOrder,
            includeArchived = showArchived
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
                                "No projects yet • Tap New to create one"
                            } else {
                                "${projects.count { !it.isArchived }} active/saved • Active project pinned first"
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
                    Button(
                        onClick = {
                            projectBeingEdited = null
                            showCreateEditDialog = true
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = c.accent,
                            contentColor = c.onAccent
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier
                            .padding(end = 10.dp)
                            .defaultMinSize(minHeight = 40.dp)
                            .testTag("add_project_button")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("New", fontSize = 12.sp, fontWeight = FontWeight.Bold)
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
                .padding(horizontal = 16.dp)
        ) {
            // Search bar
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search name, ID/code, NH, or location...", fontSize = 13.sp, color = c.textMuted) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = c.textSecondary, modifier = Modifier.size(18.dp)) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Default.Close, contentDescription = "Clear search", tint = c.textSecondary, modifier = Modifier.size(16.dp))
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = ctecsBorderlessInputColors(containerColor = c.surface, accentColor = c.accent),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("project_search_input")
            )

            Spacer(Modifier.height(10.dp))

            // Sort & Archive filter chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ProjectSortOrder.entries.forEach { order ->
                    val selected = sortOrder == order
                    FilterChip(
                        selected = selected,
                        onClick = { sortOrder = order },
                        label = { Text(order.label, fontSize = 11.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium) },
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
                        selected = showArchived,
                        onClick = { showArchived = !showArchived },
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

            Spacer(Modifier.height(10.dp))

            if (orderedProjects.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(
                            imageVector = Icons.Default.FolderOpen,
                            contentDescription = null,
                            tint = c.textMuted,
                            modifier = Modifier.size(44.dp)
                        )
                        Text(
                            text = if (searchQuery.isBlank()) "No projects yet" else "No projects match \"$searchQuery\"",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = c.textPrimary
                        )
                        Button(
                            onClick = {
                                projectBeingEdited = null
                                showCreateEditDialog = true
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent)
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Add New Project", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .testTag("smart_project_list"),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    itemsIndexed(orderedProjects, key = { _, p -> p.id }) { index, project ->
                        val primaryRoute = project.primaryRouteId?.let { routesById[it] }
                            ?: project.associatedRouteIds.firstOrNull()?.let { routesById[it] }
                        val isRecentlyAccessed = !project.isActive && index == 1 &&
                            (System.currentTimeMillis() - project.lastAccessedAtMs) < 86_400_000L

                        SmartProjectCard(
                            project = project,
                            primaryRoute = primaryRoute,
                            isRecentlyAccessed = isRecentlyAccessed,
                            onOpen = { onOpenProject(project) },
                            onActivate = { viewModel.activateManagedProject(project.id) },
                            onEdit = {
                                projectBeingEdited = project
                                showCreateEditDialog = true
                            },
                            onToggleArchive = { viewModel.archiveManagedProject(project.id, !project.isArchived) },
                            onDelete = { projectToDelete = project }
                        )
                    }
                }
            }
        }
    }

    if (showCreateEditDialog) {
        ProjectCreateEditDialog(
            existing = projectBeingEdited,
            onDismiss = {
                showCreateEditDialog = false
                projectBeingEdited = null
            },
            onSave = { draft, activateNow ->
                if (projectBeingEdited == null) {
                    viewModel.createManagedProject(draft, activateImmediately = activateNow) { created ->
                        if (activateNow) onOpenProject(created)
                    }
                } else {
                    viewModel.updateManagedProject(draft)
                }
                showCreateEditDialog = false
                projectBeingEdited = null
            }
        )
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
                        if (target.isActive) "Another saved project will automatically become active."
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
private fun SmartProjectCard(
    project: ManagedProject,
    primaryRoute: RouteEntity?,
    isRecentlyAccessed: Boolean,
    onOpen: () -> Unit,
    onActivate: () -> Unit,
    onEdit: () -> Unit,
    onToggleArchive: () -> Unit,
    onDelete: () -> Unit
) {
    val c = CtecsTheme.colors
    val border = when {
        project.isActive -> BorderStroke(1.5.dp, c.accent)
        isRecentlyAccessed -> BorderStroke(1.dp, c.accent.copy(alpha = 0.35f))
        else -> BorderStroke(1.dp, c.subtleSeparator)
    }
    val container = if (project.isActive) {
        c.accent.copy(alpha = if (c.isDark) 0.11f else 0.06f)
    } else {
        c.surface
    }

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = container),
        border = border,
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onOpen)
            .testTag("project_card_${project.id}")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Top Status & Name Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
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
                            text = project.name,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = c.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    val codeAndHighway = listOfNotNull(
                        project.projectCode.takeIf { it.isNotBlank() },
                        project.highwayName.takeIf { it.isNotBlank() && !it.equals(project.name, ignoreCase = true) }
                    ).joinToString(" • ")
                    if (codeAndHighway.isNotBlank()) {
                        Text(
                            text = codeAndHighway,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = c.accent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (isRecentlyAccessed) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = c.accent.copy(alpha = 0.14f)
                        ) {
                            Text(
                                text = "RECENT",
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = c.accent,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = when {
                            project.isActive -> c.success.copy(alpha = 0.18f)
                            project.isArchived -> c.warning.copy(alpha = 0.16f)
                            else -> c.secondarySurface
                        }
                    ) {
                        Text(
                            text = when {
                                project.isActive -> "ACTIVE"
                                project.isArchived -> "ARCHIVED"
                                else -> "INACTIVE"
                            },
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = when {
                                project.isActive -> c.success
                                project.isArchived -> c.warning
                                else -> c.textMuted
                            },
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            // Location & Chainage metadata
            val locLine = buildString {
                if (project.location.isNotBlank()) append(project.location)
                if (project.startChainage.isNotBlank() && project.endChainage.isNotBlank()) {
                    if (isNotEmpty()) append(" • ")
                    append("${project.startChainage} → ${project.endChainage}")
                }
            }
            if (locLine.isNotBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Icon(Icons.Default.LocationOn, contentDescription = null, tint = c.textMuted, modifier = Modifier.size(13.dp))
                    Text(locLine, fontSize = 12.sp, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }

            // Associated KMZ/KML Alignment Status + Last Accessed
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.LinearScale,
                        contentDescription = null,
                        tint = if (primaryRoute != null) c.success else c.textMuted,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = if (primaryRoute != null) {
                            "${primaryRoute.name} (${project.associatedRouteIds.size} KMZ)"
                        } else {
                            "No KMZ/KML attached"
                        },
                        fontSize = 11.5.sp,
                        color = if (primaryRoute != null) c.textPrimary else c.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = formatLastAccessed(project.lastAccessedAtMs),
                    fontSize = 10.5.sp,
                    color = c.textMuted
                )
            }

            // Compact Action Strip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (!project.isActive) {
                        Button(
                            onClick = onActivate,
                            shape = RoundedCornerShape(10.dp),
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
                            Text("Activate", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                        }
                    } else {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = c.success.copy(alpha = 0.12f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = c.success, modifier = Modifier.size(14.dp))
                                Text("Current Active", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = c.success)
                            }
                        }
                    }

                    OutlinedButton(
                        onClick = onOpen,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, c.subtleSeparator),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 36.dp)
                            .testTag("open_project_dashboard_${project.id}")
                    ) {
                        Text("Settings", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onEdit,
                        modifier = Modifier
                            .size(40.dp)
                            .testTag("edit_project_${project.id}")
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = "Edit project", tint = c.textSecondary, modifier = Modifier.size(17.dp))
                    }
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
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier
                            .size(40.dp)
                            .testTag("delete_project_${project.id}")
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete project", tint = c.error.copy(alpha = 0.85f), modifier = Modifier.size(17.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun ProjectCreateEditDialog(
    existing: ManagedProject?,
    onDismiss: () -> Unit,
    onSave: (ManagedProject, Boolean) -> Unit
) {
    val c = CtecsTheme.colors
    val dialogColors = rememberDialogColors()

    var name by remember(existing) { mutableStateOf(existing?.name.orEmpty()) }
    var code by remember(existing) { mutableStateOf(existing?.projectCode.orEmpty()) }
    var highway by remember(existing) { mutableStateOf(existing?.highwayName.orEmpty()) }
    var location by remember(existing) { mutableStateOf(existing?.location.orEmpty()) }
    var startCh by remember(existing) { mutableStateOf(existing?.startChainage.orEmpty()) }
    var endCh by remember(existing) { mutableStateOf(existing?.endChainage.orEmpty()) }
    var activateNow by remember(existing) { mutableStateOf(existing == null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = dialogColors.shape,
        containerColor = dialogColors.containerColor,
        tonalElevation = 0.dp,
        title = {
            Text(
                text = if (existing == null) "Add New Project" else "Edit Project",
                fontWeight = FontWeight.Bold,
                color = dialogColors.titleColor
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; errorMsg = null },
                    label = { Text("Project Name *") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = ctecsBorderlessInputColors(containerColor = c.secondarySurface, accentColor = c.accent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("dialog_project_name_input")
                )
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it },
                    label = { Text("Project ID / Code") },
                    placeholder = { Text("e.g. NH44-PKG2", color = c.textMuted) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = ctecsBorderlessInputColors(containerColor = c.secondarySurface, accentColor = c.accent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("dialog_project_code_input")
                )
                OutlinedTextField(
                    value = highway,
                    onValueChange = { highway = it },
                    label = { Text("Highway Name / NH Number") },
                    placeholder = { Text("e.g. NH-44", color = c.textMuted) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = ctecsBorderlessInputColors(containerColor = c.secondarySurface, accentColor = c.accent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("dialog_project_highway_input")
                )
                OutlinedTextField(
                    value = location,
                    onValueChange = { location = it },
                    label = { Text("Project Location / Stretch") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = ctecsBorderlessInputColors(containerColor = c.secondarySurface, accentColor = c.accent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("dialog_project_location_input")
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = startCh,
                        onValueChange = { startCh = it },
                        label = { Text("Start Ch.") },
                        placeholder = { Text("e.g. 0+000", color = c.textMuted) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = ctecsBorderlessInputColors(containerColor = c.secondarySurface, accentColor = c.accent),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = endCh,
                        onValueChange = { endCh = it },
                        label = { Text("End Ch.") },
                        placeholder = { Text("e.g. 50+000", color = c.textMuted) },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = ctecsBorderlessInputColors(containerColor = c.secondarySurface, accentColor = c.accent),
                        modifier = Modifier.weight(1f)
                    )
                }
                if (existing == null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { activateNow = !activateNow }
                    ) {
                        Checkbox(checked = activateNow, onCheckedChange = { activateNow = it })
                        Text("Activate immediately after creation", fontSize = 12.5.sp, color = c.textPrimary)
                    }
                }
                errorMsg?.let {
                    Text(it, fontSize = 11.5.sp, color = c.error)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cleanName = name.trim()
                    if (cleanName.isEmpty()) {
                        errorMsg = "Please enter a project name."
                        return@Button
                    }
                    val draft = (existing ?: ManagedProject(name = cleanName)).copy(
                        name = cleanName,
                        projectCode = code.trim(),
                        highwayName = highway.trim(),
                        location = location.trim(),
                        startChainage = startCh.trim(),
                        endChainage = endCh.trim()
                    )
                    onSave(draft, activateNow)
                },
                colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                modifier = Modifier.testTag("dialog_save_project_button")
            ) {
                Text("Save", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = dialogColors.textSecondaryColor)
            }
        }
    )
}

private fun formatLastAccessed(timestampMs: Long): String {
    if (timestampMs <= 0L) return ""
    val diff = (System.currentTimeMillis() - timestampMs).coerceAtLeast(0L)
    return when {
        diff < 60_000L -> "Just now"
        diff < 3_600_000L -> "${diff / 60_000L}m ago"
        diff < 86_400_000L -> "${diff / 3_600_000L}h ago"
        else -> SimpleDateFormat("dd MMM", Locale.US).format(Date(timestampMs))
    }
}
