package com.example.ui.projects

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.FactCheck
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Engineering
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.LinearScale
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.backup.ProjectPackageRecordCodec
import com.example.model.ManagedProject
import com.example.model.ProjectDashboardCategory
import com.example.model.ProjectDashboardSection
import com.example.ui.MainViewModel
import com.example.ui.theme.CtecsTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProjectDashboardScreen(
    viewModel: MainViewModel,
    project: ManagedProject,
    onNavigateBackToList: () -> Unit,
    onNavigateToSurvey: () -> Unit,
    onNavigateToNotes: () -> Unit,
    onNavigateToPhotos: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    val selectedSection by viewModel.selectedProjectDashboardSection.collectAsStateWithLifecycle()
    val allRoutes by viewModel.allRoutes.collectAsStateWithLifecycle()
    val allActivities by viewModel.allSmartActivities.collectAsStateWithLifecycle()
    val allReports by viewModel.allDailyProjectReports.collectAsStateWithLifecycle()
    val allQc by viewModel.allQcRecords.collectAsStateWithLifecycle()
    val allPhotos by viewModel.allPhotos.collectAsStateWithLifecycle()
    val allSurveys by viewModel.allSurveySessions.collectAsStateWithLifecycle()

    val projectKmzRoutes = remember(project, allRoutes) {
        viewModel.getRoutesForProject(project, allRoutes)
    }
    val projectActivitiesCount = remember(project, allActivities) {
        allActivities.count {
            ProjectPackageRecordCodec.matchesProjectKey(project, it.projectId) ||
                ProjectPackageRecordCodec.matchesProjectKey(project, it.projectName)
        }
    }
    val projectReportsCount = remember(project, allReports) {
        allReports.count {
            ProjectPackageRecordCodec.matchesProjectKey(project, it.projectId) ||
                ProjectPackageRecordCodec.matchesProjectKey(project, it.projectName)
        }
    }
    val projectQcCount = remember(project, allQc) {
        allQc.count { ProjectPackageRecordCodec.matchesProjectKey(project, it.projectId) }
    }
    val projectPhotosCount = remember(project, allPhotos) {
        allPhotos.count { ProjectPackageRecordCodec.matchesProjectKey(project, it.highwayId) }
    }
    val projectSurveysCount = remember(project, allSurveys) {
        allSurveys.count {
            ProjectPackageRecordCodec.matchesProjectKey(project, it.projectName) ||
                ProjectPackageRecordCodec.matchesProjectKey(project, it.highwayName)
        }
    }

    var expandedCategories by remember(project.id) {
        mutableStateOf(emptySet<ProjectDashboardCategory>())
    }

    BackHandler {
        if (selectedSection != null) {
            viewModel.selectProjectDashboardSection(null)
        } else {
            onNavigateBackToList()
        }
    }

    val screenBg = when {
        c.isPencilArt -> androidx.compose.ui.graphics.Color.Transparent
        c.isDark -> androidx.compose.ui.graphics.Color(0xFF000000)
        else -> c.background
    }
    val headerBg = when {
        c.isPencilArt -> androidx.compose.ui.graphics.Color.Transparent
        c.isDark -> androidx.compose.ui.graphics.Color(0xFF05070A)
        else -> c.background
    }

    Scaffold(
        containerColor = screenBg,
        topBar = {
            Column(modifier = Modifier.background(headerBg)) {
                TopAppBar(
                    title = {
                        Text(
                            text = selectedSection?.title ?: project.name,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            color = c.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("project_dashboard_title")
                        )
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = {
                                if (selectedSection != null) {
                                    viewModel.selectProjectDashboardSection(null)
                                } else {
                                    onNavigateBackToList()
                                }
                            },
                            modifier = Modifier.testTag("project_dashboard_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back",
                                tint = c.textPrimary
                            )
                        }
                    },
                    actions = {
                        if (project.isActive) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = c.success.copy(alpha = 0.14f),
                                modifier = Modifier
                                    .padding(end = 14.dp)
                                    .testTag("dashboard_project_status_badge")
                            ) {
                                Text(
                                    text = "ACTIVE",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = c.success,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        } else {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = c.secondarySurface,
                                modifier = Modifier
                                    .padding(end = 14.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { viewModel.activateManagedProject(project.id) }
                                    .testTag("dashboard_activate_project_button")
                            ) {
                                Text(
                                    text = "INACTIVE",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = c.textSecondary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = headerBg,
                        titleContentColor = c.textPrimary
                    )
                )
                HorizontalDivider(thickness = 0.5.dp, color = c.subtleSeparator)
            }
        },
        modifier = modifier
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(screenBg)
                .padding(innerPadding)
        ) {
            when (selectedSection) {
                null -> {
                    ProjectDashboardCategoryIndex(
                        project = project,
                        alignmentsCount = projectKmzRoutes.size,
                        calibrationsCount = project.projectCalibration?.totalValidCalibrationCount ?: project.calibrations.size,
                        routesCount = project.savedRoutes.size,
                        documentsCount = project.relatedLinks.size,
                        expandedCategories = expandedCategories,
                        onToggleCategory = { category ->
                            expandedCategories = if (category in expandedCategories) {
                                expandedCategories - category
                            } else {
                                expandedCategories + category
                            }
                        },
                        onSelectSection = { viewModel.selectProjectDashboardSection(it) }
                    )
                }
                ProjectDashboardSection.PROJECT_INFO -> ProjectInformationSection(
                    project = project,
                    onSave = { updated -> viewModel.updateManagedProject(updated) },
                    isProjectIdAvailable = { candidate ->
                        viewModel.isProjectIdAvailable(candidate, excludeInternalId = project.id)
                    }
                )
                ProjectDashboardSection.MORTH_SPECIFICATIONS -> ProjectMorthSettingsSection(
                    project = project,
                    onSaveProfile = { profile ->
                        viewModel.updateProjectMorthSpecProfile(project.id, profile)
                    }
                )
                ProjectDashboardSection.HIGHWAY_ALIGNMENT -> HighwayAlignmentSystemSection(
                    viewModel = viewModel,
                    project = project,
                    projectRoutes = projectKmzRoutes,
                    onOpenCalibration = {
                        viewModel.selectProjectDashboardSection(ProjectDashboardSection.CHAINAGE_CALIBRATION)
                    }
                )
                ProjectDashboardSection.KMZ_KML_MANAGEMENT -> KmzKmlManagementSection(
                    viewModel = viewModel,
                    project = project,
                    projectRoutes = projectKmzRoutes
                )
                ProjectDashboardSection.CAMERA_CONFIG -> ProjectCameraConfigSection(
                    viewModel = viewModel,
                    project = project,
                    onDone = { viewModel.selectProjectDashboardSection(null) }
                )
                ProjectDashboardSection.CHAINAGE_CALIBRATION -> ProjectChainageCalibrationSection(
                    viewModel = viewModel,
                    project = project
                )
                ProjectDashboardSection.GPS_DIRECTION -> ProjectGpsDirectionSection(
                    viewModel = viewModel,
                    project = project
                )
                ProjectDashboardSection.ROUTES -> ProjectRoutesSection(
                    viewModel = viewModel,
                    project = project,
                    projectKmzRoutes = projectKmzRoutes,
                    onLaunchSurvey = {
                        if (!project.isActive) viewModel.activateManagedProject(project.id)
                        onNavigateToSurvey()
                    }
                )
                ProjectDashboardSection.SURVEY_DPR -> ProjectSurveyDprSection(
                    viewModel = viewModel,
                    project = project,
                    onLaunchSurvey = {
                        if (!project.isActive) viewModel.activateManagedProject(project.id)
                        onNavigateToSurvey()
                    },
                    onOpenDprNotes = {
                        if (!project.isActive) viewModel.activateManagedProject(project.id)
                        onNavigateToNotes()
                    }
                )
                ProjectDashboardSection.PROGRESS_RECORDS -> ProjectProgressRecordsSection(
                    viewModel = viewModel,
                    project = project,
                    onOpenGallery = onNavigateToPhotos,
                    onOpenNotes = {
                        if (!project.isActive) viewModel.activateManagedProject(project.id)
                        onNavigateToNotes()
                    }
                )
                ProjectDashboardSection.QC_RECORDS -> ProjectQcRecordsSection(
                    viewModel = viewModel,
                    project = project,
                    onOpenNotes = {
                        if (!project.isActive) viewModel.activateManagedProject(project.id)
                        onNavigateToNotes()
                    }
                )
                ProjectDashboardSection.DOCUMENTS_LINKS -> ProjectRelatedLinksSection(
                    viewModel = viewModel,
                    project = project
                )
                ProjectDashboardSection.EXPORT_PROJECT -> ProjectExportSection(
                    viewModel = viewModel,
                    project = project,
                    kmzCount = projectKmzRoutes.size,
                    recordsCount = projectActivitiesCount + projectReportsCount + projectQcCount + projectPhotosCount + projectSurveysCount
                )
                ProjectDashboardSection.IMPORT_PROJECT -> ProjectImportSection(
                    viewModel = viewModel
                )
            }
        }
    }
}

@Composable
private fun ProjectDashboardCategoryIndex(
    project: ManagedProject,
    alignmentsCount: Int,
    calibrationsCount: Int,
    routesCount: Int,
    documentsCount: Int,
    expandedCategories: Set<ProjectDashboardCategory>,
    onToggleCategory: (ProjectDashboardCategory) -> Unit,
    onSelectSection: (ProjectDashboardSection) -> Unit
) {
    val c = CtecsTheme.colors
    val projectMorthBanner = remember(project.id, project.morthSpecProfile) {
        com.example.morth.MorthComplianceEngine.buildModuleComplianceBanner(
            moduleKey = "PROJECTS",
            project = project
        )
    }

    val screenBg = if (c.isDark) androidx.compose.ui.graphics.Color(0xFF000000) else c.background

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(screenBg)
            .testTag("project_dashboard_index"),
        contentPadding = PaddingValues(bottom = 16.dp)
    ) {
        // Compact 4-count Summary Strip: Alignments | Calibrations | Routes | Documents
        item(key = "summary_strip") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(screenBg)
                    .padding(horizontal = 8.dp, vertical = 10.dp)
                    .testTag("project_dashboard_summary_strip"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SummaryStatCell("Alignments", alignmentsCount, Modifier.weight(1f))
                SummaryVerticalDivider()
                SummaryStatCell("Calibrations", calibrationsCount, Modifier.weight(1f))
                SummaryVerticalDivider()
                SummaryStatCell("Routes", routesCount, Modifier.weight(1f))
                SummaryVerticalDivider()
                SummaryStatCell("Documents", documentsCount, Modifier.weight(1f))
            }
            HorizontalDivider(thickness = 0.5.dp, color = c.subtleSeparator)
        }

        item(key = "morth_compliance_strip") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                com.example.ui.components.MorthComplianceHintStrip(
                    banner = projectMorthBanner,
                    actionLabel = "Specs",
                    onActionClick = { onSelectSection(ProjectDashboardSection.MORTH_SPECIFICATIONS) }
                )
            }
        }

        // Exactly 5 Compact Expandable Category Rows
        items(ProjectDashboardCategory.entries, key = { it.name }) { category ->
            val isExpanded = category in expandedCategories
            val arrowRotation by animateFloatAsState(
                targetValue = if (isExpanded) 180f else 0f,
                animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
                label = "category_arrow_${category.id}"
            )

            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .background(screenBg)
                        .clickable { onToggleCategory(category) }
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                        .testTag("project_category_${category.name.lowercase()}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = categoryIcon(category),
                        contentDescription = null,
                        tint = c.accent,
                        modifier = Modifier.size(19.dp)
                    )
                    Text(
                        text = category.title,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = c.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowDown,
                        contentDescription = if (isExpanded) "Collapse ${category.title}" else "Expand ${category.title}",
                        tint = c.textSecondary,
                        modifier = Modifier
                            .size(19.dp)
                            .rotate(arrowRotation)
                    )
                }

                AnimatedVisibility(
                    visible = isExpanded,
                    enter = fadeIn(tween(150)) + expandVertically(tween(180)),
                    exit = fadeOut(tween(120)) + shrinkVertically(tween(150))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(screenBg)
                    ) {
                        category.sections.forEach { section ->
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = c.subtleSeparator,
                                modifier = Modifier.padding(start = 46.dp, end = 16.dp)
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .clickable { onSelectSection(section) }
                                    .padding(start = 46.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)
                                    .testTag("project_section_${section.name.lowercase()}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = sectionIcon(section),
                                    contentDescription = null,
                                    tint = c.accent,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = section.title,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = c.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = c.textMuted,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(thickness = 0.5.dp, color = c.subtleSeparator)
            }
        }
    }
}

@Composable
private fun SummaryStatCell(
    label: String,
    count: Int,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = count.toString(),
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            color = c.accent,
            maxLines = 1
        )
        Text(
            text = label,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = c.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SummaryVerticalDivider() {
    val c = CtecsTheme.colors
    Box(
        modifier = Modifier
            .width(1.dp)
            .height(24.dp)
            .background(c.subtleSeparator)
    )
}

private fun categoryIcon(category: ProjectDashboardCategory): ImageVector = when (category) {
    ProjectDashboardCategory.PROJECT_SETUP -> Icons.Default.Tune
    ProjectDashboardCategory.CHAINAGE_GPS -> Icons.Default.MyLocation
    ProjectDashboardCategory.FIELD_OPERATIONS -> Icons.Default.Engineering
    ProjectDashboardCategory.RECORDS_DOCUMENTS -> Icons.Default.Description
    ProjectDashboardCategory.BACKUP_RESTORE -> Icons.Default.FolderZip
}

private fun sectionIcon(section: ProjectDashboardSection): ImageVector = when (section) {
    ProjectDashboardSection.PROJECT_INFO -> Icons.Default.Info
    ProjectDashboardSection.MORTH_SPECIFICATIONS -> Icons.Default.VerifiedUser
    ProjectDashboardSection.HIGHWAY_ALIGNMENT -> Icons.Default.Map
    ProjectDashboardSection.KMZ_KML_MANAGEMENT -> Icons.Default.LinearScale
    ProjectDashboardSection.CAMERA_CONFIG -> Icons.Default.CameraAlt
    ProjectDashboardSection.CHAINAGE_CALIBRATION -> Icons.Default.Tune
    ProjectDashboardSection.GPS_DIRECTION -> Icons.Default.MyLocation
    ProjectDashboardSection.ROUTES -> Icons.AutoMirrored.Filled.AltRoute
    ProjectDashboardSection.SURVEY_DPR -> Icons.Default.Engineering
    ProjectDashboardSection.PROGRESS_RECORDS -> Icons.Default.Assessment
    ProjectDashboardSection.QC_RECORDS -> Icons.AutoMirrored.Filled.FactCheck
    ProjectDashboardSection.DOCUMENTS_LINKS -> Icons.Default.Link
    ProjectDashboardSection.EXPORT_PROJECT -> Icons.Default.FolderZip
    ProjectDashboardSection.IMPORT_PROJECT -> Icons.Default.Download
}
