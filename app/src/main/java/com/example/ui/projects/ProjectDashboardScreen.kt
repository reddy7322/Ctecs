package com.example.ui.projects

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AltRoute
import androidx.compose.material.icons.filled.Assessment
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Engineering
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LinearScale
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.backup.ProjectPackageRecordCodec
import com.example.model.ManagedProject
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

    BackHandler {
        if (selectedSection != null) {
            viewModel.selectProjectDashboardSection(null)
        } else {
            onNavigateBackToList()
        }
    }

    Scaffold(
        containerColor = c.background,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = selectedSection?.title ?: project.name,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            color = c.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (selectedSection != null) {
                                "${project.projectCode.ifBlank { project.id }} • ${project.name}"
                            } else {
                                listOfNotNull(
                                    project.projectCode.ifBlank { project.id }.takeIf { it.isNotBlank() },
                                    project.location.ifBlank { project.highwayName }.takeIf { it.isNotBlank() && !it.equals(project.name, ignoreCase = true) },
                                    if (project.startChainage.isNotBlank() && project.endChainage.isNotBlank()) {
                                        "Ch. ${project.startChainage} – ${project.endChainage}"
                                    } else {
                                        null
                                    }
                                ).joinToString(" • ")
                            },
                            fontSize = 11.sp,
                            color = c.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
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
                            shape = RoundedCornerShape(10.dp),
                            color = c.success.copy(alpha = 0.16f),
                            modifier = Modifier.padding(end = 12.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = c.success, modifier = Modifier.size(13.dp))
                                Text("ACTIVE", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = c.success)
                            }
                        }
                    } else {
                        Button(
                            onClick = { viewModel.activateManagedProject(project.id) },
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                            modifier = Modifier
                                .padding(end = 10.dp)
                                .defaultMinSize(minHeight = 36.dp)
                                .testTag("dashboard_activate_project_button")
                        ) {
                            Text("Activate", fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                        }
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
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (selectedSection) {
                null -> {
                    ProjectDashboardIndexList(
                        project = project,
                        kmzCount = projectKmzRoutes.size,
                        primaryKmzName = projectKmzRoutes.firstOrNull { it.id == project.primaryRouteId }?.name
                            ?: projectKmzRoutes.firstOrNull()?.name,
                        surveysCount = projectSurveysCount,
                        dprCount = projectReportsCount,
                        recordsCount = projectActivitiesCount + projectQcCount + projectPhotosCount,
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
                ProjectDashboardSection.HIGHWAY_ALIGNMENT -> HighwayAlignmentSystemSection(
                    viewModel = viewModel,
                    project = project,
                    projectRoutes = projectKmzRoutes,
                    onOpenCalibration = { viewModel.selectProjectDashboardSection(ProjectDashboardSection.CHAINAGE_CALIBRATION) }
                )
                ProjectDashboardSection.KMZ_KML_MANAGEMENT -> KmzKmlManagementSection(
                    viewModel = viewModel,
                    project = project,
                    projectRoutes = projectKmzRoutes
                )
                ProjectDashboardSection.CHAINAGE_CALIBRATION -> ProjectChainageCalibrationSection(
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
                ProjectDashboardSection.GPS_DIRECTION -> ProjectGpsDirectionSection(
                    viewModel = viewModel,
                    project = project
                )
                ProjectDashboardSection.CAMERA_CONFIG -> ProjectCameraConfigSection(
                    project = project,
                    onSave = { updated -> viewModel.updateManagedProject(updated) }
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
private fun ProjectDashboardIndexList(
    project: ManagedProject,
    kmzCount: Int,
    primaryKmzName: String?,
    surveysCount: Int,
    dprCount: Int,
    recordsCount: Int,
    onSelectSection: (ProjectDashboardSection) -> Unit
) {
    val c = CtecsTheme.colors
    val metaTags = remember(project) {
        listOfNotNull(
            project.workType.ifBlank { project.cameraConfig.defaultWorkType }.takeIf { it.isNotBlank() },
            project.natureOfWork.takeIf { it.isNotBlank() },
            project.laneConfiguration.takeIf { it.isNotBlank() }
        ).joinToString("  •  ")
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("project_dashboard_index"),
        contentPadding = PaddingValues(bottom = 24.dp)
    ) {
        // Compact Borderless Project Metadata & Counts Strip
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.surface)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (metaTags.isNotBlank()) {
                    Text(
                        text = metaTags,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = c.accent,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OverviewStat("Alignments", kmzCount.toString())
                    OverviewStat("Calibrations", project.calibrations.size.toString())
                    OverviewStat("Routes", project.savedRoutes.size.toString())
                    OverviewStat("Links", project.relatedLinks.size.toString())
                }
            }
            HorizontalDivider(color = c.subtleSeparator)
        }

        items(ProjectDashboardSection.entries, key = { it.name }) { section ->
            val (icon, subtitle) = sectionMeta(
                section = section,
                project = project,
                kmzCount = kmzCount,
                primaryKmzName = primaryKmzName,
                surveysCount = surveysCount,
                dprCount = dprCount,
                recordsCount = recordsCount
            )
            ProjectSectionRowCard(
                number = section.ordinal + 1,
                title = section.title,
                subtitle = subtitle,
                icon = icon,
                testTag = "project_section_${section.name.lowercase()}",
                onClick = { onSelectSection(section) }
            )
            HorizontalDivider(
                color = c.subtleSeparator,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }
    }
}

@Composable
private fun OverviewStat(label: String, value: String) {
    val c = CtecsTheme.colors
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = c.accent)
        Text(label, fontSize = 10.5.sp, color = c.textSecondary)
    }
}

@Composable
private fun ProjectSectionRowCard(
    number: Int,
    title: String,
    subtitle: String,
    icon: ImageVector,
    testTag: String,
    onClick: () -> Unit
) {
    val c = CtecsTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 60.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(c.accent.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = c.accent, modifier = Modifier.size(19.dp))
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "$number. $title",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = c.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                fontSize = 11.5.sp,
                color = c.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = c.textMuted,
            modifier = Modifier.size(20.dp)
        )
    }
}

private fun sectionMeta(
    section: ProjectDashboardSection,
    project: ManagedProject,
    kmzCount: Int,
    primaryKmzName: String?,
    surveysCount: Int,
    dprCount: Int,
    recordsCount: Int
): Pair<ImageVector, String> = when (section) {
    ProjectDashboardSection.PROJECT_INFO ->
        Icons.Default.Info to listOfNotNull(
            project.projectCode.ifBlank { project.id }.takeIf { it.isNotBlank() },
            project.location.ifBlank { project.highwayName }.takeIf { it.isNotBlank() },
            project.workType.ifBlank { project.cameraConfig.defaultWorkType }.takeIf { it.isNotBlank() }
        ).joinToString(" • ").ifBlank { "Details, classification & chainage range" }
    ProjectDashboardSection.HIGHWAY_ALIGNMENT ->
        Icons.Default.Map to (primaryKmzName?.let { "Primary: $it • Offline corridor cache" } ?: "Select alignment, preview & offline cache")
    ProjectDashboardSection.KMZ_KML_MANAGEMENT ->
        Icons.Default.LinearScale to "$kmzCount file(s) • Upload KMZ/KML, URL, preview & replace"
    ProjectDashboardSection.CHAINAGE_CALIBRATION ->
        Icons.Default.Tune to "${project.calibrations.size} reference(s) • ±2 km manual calibration"
    ProjectDashboardSection.ROUTES ->
        Icons.Default.AltRoute to "${project.savedRoutes.size} saved route(s) • Map & alignment survey"
    ProjectDashboardSection.GPS_DIRECTION ->
        Icons.Default.MyLocation to "±${project.gpsDirectionConfig.gpsAccuracyThresholdMeters.toInt()}m • ${project.gpsDirectionConfig.routeMatchingRadiusMeters.toInt()}m radius • ${project.gpsDirectionConfig.directionControlMode.name}"
    ProjectDashboardSection.CAMERA_CONFIG ->
        Icons.Default.CameraAlt to "Side: ${project.cameraConfig.defaultRoadSide} • Work: ${project.workType.ifBlank { project.cameraConfig.defaultWorkType }.ifBlank { "None" }}"
    ProjectDashboardSection.SURVEY_DPR ->
        Icons.Default.Engineering to "$surveysCount survey(s) • $dprCount DPR report(s)"
    ProjectDashboardSection.PROGRESS_RECORDS ->
        Icons.Default.Assessment to "$recordsCount site progress, QC & photo records"
    ProjectDashboardSection.DOCUMENTS_LINKS ->
        Icons.Default.Link to "${project.relatedLinks.size} link(s) • Drawings, DPR, QC & Contract"
    ProjectDashboardSection.EXPORT_PROJECT ->
        Icons.Default.FolderZip to "Export complete ZIP with KMZ, records & checksums"
    ProjectDashboardSection.IMPORT_PROJECT ->
        Icons.Default.Download to "Validate & restore project package (.zip)"
}
