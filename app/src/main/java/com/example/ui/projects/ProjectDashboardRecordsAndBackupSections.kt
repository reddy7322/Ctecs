package com.example.ui.projects

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Engineering
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Warning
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.backup.ProjectImportConflictMode
import com.example.backup.ProjectPackageRecordCodec
import com.example.model.ManagedProject
import com.example.model.ProjectRelatedLink
import com.example.ui.MainViewModel
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.rememberDialogColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// =========================================================================
// CAMERA CONFIGURATION (Project-Specific Settings & Overrides Only)
// Global camera defaults apply automatically without duplication.
// =========================================================================
@Composable
fun ProjectCameraConfigSection(
    project: ManagedProject,
    onSave: (ManagedProject) -> Unit
) {
    val c = CtecsTheme.colors
    val cfg = project.cameraConfig

    var showProjectInfo by remember(project.id) { mutableStateOf(cfg.showProjectInfo) }
    var showChainage by remember(project.id) { mutableStateOf(cfg.showChainage) }
    var showTimestampProjectId by remember(project.id) { mutableStateOf(cfg.showTimestampProjectId) }
    var showTimestampWorkType by remember(project.id) { mutableStateOf(cfg.showTimestampWorkType) }
    var showTimestampStretchName by remember(project.id) { mutableStateOf(cfg.showTimestampStretchName) }
    var showTimestampNatureOfWork by remember(project.id) { mutableStateOf(cfg.showTimestampNatureOfWork) }
    var defaultRoadSide by remember(project.id) { mutableStateOf(cfg.defaultRoadSide) }
    var defaultLane by remember(project.id) { mutableStateOf(cfg.defaultLane) }
    var defaultActivity by remember(project.id) { mutableStateOf(cfg.defaultActivity) }
    var defaultSubActivity by remember(project.id) { mutableStateOf(cfg.defaultSubActivity) }
    var customDescription by remember(project.id) { mutableStateOf(cfg.customDescription) }
    var separator by remember(project.id) { mutableStateOf(cfg.separator) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("project_camera_config_section"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "Global camera settings apply automatically. Adjust only project-specific stamp overrides below.",
            fontSize = 11.5.sp,
            color = c.textSecondary
        )

        Card(
            shape = RoundedCornerShape(14.dp),
            colors = CardDefaults.cardColors(containerColor = c.surface),
            border = BorderStroke(1.dp, c.subtleSeparator)
        ) {
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("Project Stamp Overrides", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = c.textPrimary)
                ProjectSwitchRow(
                    title = "Show Project Info",
                    checked = showProjectInfo,
                    onCheckedChange = { showProjectInfo = it },
                    testTag = "project_cam_show_info"
                )
                ProjectSwitchRow(
                    title = "Show Chainage Stamp",
                    checked = showChainage,
                    onCheckedChange = { showChainage = it },
                    testTag = "project_cam_show_chainage"
                )
                ProjectSwitchRow(
                    title = "Project ID in Timestamp",
                    checked = showTimestampProjectId,
                    onCheckedChange = { showTimestampProjectId = it },
                    testTag = "project_cam_show_project_id"
                )
                ProjectSwitchRow(
                    title = "Work Type in Timestamp",
                    checked = showTimestampWorkType,
                    onCheckedChange = { showTimestampWorkType = it },
                    testTag = "project_cam_show_work_type"
                )
                ProjectSwitchRow(
                    title = "Stretch Name in Timestamp",
                    checked = showTimestampStretchName,
                    onCheckedChange = { showTimestampStretchName = it },
                    testTag = "project_cam_show_stretch"
                )
                ProjectSwitchRow(
                    title = "Nature of Work in Timestamp",
                    checked = showTimestampNatureOfWork,
                    onCheckedChange = { showTimestampNatureOfWork = it },
                    testTag = "project_cam_show_nature"
                )
            }
        }

        Text("Road Side Override", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("RHS", "LHS", "BHS", "MEDIAN", "NONE").forEach { side ->
                val selected = defaultRoadSide.equals(side, ignoreCase = true)
                FilterChip(
                    selected = selected,
                    onClick = { defaultRoadSide = side },
                    label = { Text(side, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold) },
                    border = null,
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = c.accent.copy(alpha = 0.18f),
                        selectedLabelColor = c.accent,
                        containerColor = c.surface,
                        labelColor = c.textSecondary
                    )
                )
            }
        }

        ProjectField("Lane Override", defaultLane, { defaultLane = it }, "project_cam_lane")
        ProjectField("Activity Override", defaultActivity, { defaultActivity = it }, "project_cam_activity")
        ProjectField("Sub-Activity Override", defaultSubActivity, { defaultSubActivity = it }, "project_cam_subactivity")
        ProjectField("Custom Tag / Description", customDescription, { customDescription = it }, "project_cam_desc")
        ProjectField("Field Separator", separator, { separator = it }, "project_cam_separator")

        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    val defaults = com.example.model.ProjectCameraConfig(
                        defaultWorkType = project.workType.ifBlank { cfg.defaultWorkType }
                    )
                    showProjectInfo = defaults.showProjectInfo
                    showChainage = defaults.showChainage
                    showTimestampProjectId = defaults.showTimestampProjectId
                    showTimestampWorkType = defaults.showTimestampWorkType
                    showTimestampStretchName = defaults.showTimestampStretchName
                    showTimestampNatureOfWork = defaults.showTimestampNatureOfWork
                    defaultRoadSide = defaults.defaultRoadSide
                    defaultLane = defaults.defaultLane
                    defaultActivity = defaults.defaultActivity
                    defaultSubActivity = defaults.defaultSubActivity
                    customDescription = defaults.customDescription
                    separator = defaults.separator
                    onSave(project.copy(cameraConfig = defaults))
                },
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, c.subtleSeparator),
                modifier = Modifier
                    .weight(0.85f)
                    .height(46.dp)
                    .testTag("reset_project_camera_config_button")
            ) {
                Text("Use Defaults", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
            }
            Button(
                onClick = {
                    onSave(
                        project.copy(
                            cameraConfig = cfg.copy(
                                showProjectInfo = showProjectInfo,
                                showChainage = showChainage,
                                showTimestampProjectId = showTimestampProjectId,
                                showTimestampWorkType = showTimestampWorkType,
                                showTimestampStretchName = showTimestampStretchName,
                                showTimestampNatureOfWork = showTimestampNatureOfWork,
                                defaultRoadSide = defaultRoadSide,
                                defaultLane = defaultLane.trim(),
                                defaultWorkType = project.workType.ifBlank { cfg.defaultWorkType },
                                defaultActivity = defaultActivity.trim(),
                                defaultSubActivity = defaultSubActivity.trim(),
                                customDescription = customDescription.trim(),
                                separator = separator.ifBlank { "||" }
                            )
                        )
                    )
                },
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                modifier = Modifier
                    .weight(1.15f)
                    .height(46.dp)
                    .testTag("save_project_camera_config_button")
            ) {
                Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(6.dp))
                Text("Save Overrides", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

// =========================================================================
// SECTION 8: SURVEY & DPR
// =========================================================================
@Composable
fun ProjectSurveyDprSection(
    viewModel: MainViewModel,
    project: ManagedProject,
    onLaunchSurvey: () -> Unit,
    onOpenDprNotes: () -> Unit
) {
    val c = CtecsTheme.colors
    val allSurveys by viewModel.allSurveySessions.collectAsStateWithLifecycle()
    val allReports by viewModel.allDailyProjectReports.collectAsStateWithLifecycle()

    val projectSurveys = remember(project, allSurveys) {
        allSurveys.filter {
            ProjectPackageRecordCodec.matchesProjectKey(project, it.projectName) ||
                ProjectPackageRecordCodec.matchesProjectKey(project, it.highwayName)
        }
    }
    val projectReports = remember(project, allReports) {
        allReports.filter {
            ProjectPackageRecordCodec.matchesProjectKey(project, it.projectId) ||
                ProjectPackageRecordCodec.matchesProjectKey(project, it.projectName)
        }
    }

    val cfg = project.surveyDprConfig
    var surveyDir by remember(project.id) { mutableStateOf(cfg.defaultSurveyDirection) }
    var surveyLane by remember(project.id) { mutableStateOf(cfg.defaultSurveyLane) }
    var preparedBy by remember(project.id) { mutableStateOf(cfg.dprPreparedBy) }
    var verifiedBy by remember(project.id) { mutableStateOf(cfg.dprVerifiedBy) }
    var defaultRemarks by remember(project.id) { mutableStateOf(cfg.dprDefaultRemarks) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)
    ) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onLaunchSurvey,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                    modifier = Modifier.weight(1f).height(48.dp)
                ) {
                    Icon(Icons.Default.Engineering, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Live Survey", fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onOpenDprNotes,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, c.accent.copy(alpha = 0.5f)),
                    modifier = Modifier.weight(1f).height(48.dp)
                ) {
                    Icon(Icons.Default.Description, contentDescription = null, tint = c.accent, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Open DPR", fontWeight = FontWeight.Bold, color = c.accent)
                }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = c.surface),
                border = BorderStroke(1.dp, c.subtleSeparator)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Project Survey & DPR Defaults", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = c.textPrimary)
                    ProjectField("Default Survey Direction", surveyDir, { surveyDir = it }, "project_survey_dir")
                    ProjectField("Default Survey Lane", surveyLane, { surveyLane = it }, "project_survey_lane")
                    ProjectField("DPR Prepared By", preparedBy, { preparedBy = it }, "project_dpr_prepared")
                    ProjectField("DPR Verified By", verifiedBy, { verifiedBy = it }, "project_dpr_verified")
                    ProjectField("Default DPR Remarks", defaultRemarks, { defaultRemarks = it }, "project_dpr_remarks", singleLine = false)
                    Button(
                        onClick = {
                            viewModel.updateManagedProject(
                                project.copy(
                                    surveyDprConfig = cfg.copy(
                                        defaultSurveyDirection = surveyDir.trim(),
                                        defaultSurveyLane = surveyLane.trim(),
                                        dprPreparedBy = preparedBy.trim(),
                                        dprVerifiedBy = verifiedBy.trim(),
                                        dprDefaultRemarks = defaultRemarks.trim()
                                    )
                                )
                            )
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                        modifier = Modifier.fillMaxWidth().height(44.dp)
                    ) {
                        Text("Save Survey & DPR Config", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        item {
            Text("Saved Survey Sessions (${projectSurveys.size})", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = c.textPrimary)
        }
        if (projectSurveys.isEmpty()) {
            item { Text("No survey sessions recorded for '${project.name}' yet.", fontSize = 12.sp, color = c.textSecondary) }
        } else {
            items(projectSurveys, key = { it.id }) { session ->
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = c.surface),
                    border = BorderStroke(1.dp, c.subtleSeparator),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(session.name.ifBlank { session.projectName }, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = c.textPrimary)
                        Text("Status: ${session.status} • %.0fm covered • ${session.direction}".format(Locale.US, session.totalDistanceTravelledMetres), fontSize = 11.5.sp, color = c.textSecondary)
                    }
                }
            }
        }

        item {
            Text("Saved DPR Reports (${projectReports.size})", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = c.textPrimary)
        }
        if (projectReports.isEmpty()) {
            item { Text("No DPR reports generated for '${project.name}' yet.", fontSize = 12.sp, color = c.textSecondary) }
        } else {
            items(projectReports, key = { it.id }) { report ->
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = c.surface),
                    border = BorderStroke(1.dp, c.subtleSeparator),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("DPR ${report.reportDate}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = c.textPrimary)
                        Text("${report.activityCount} activities • ${report.dailySummary.take(80)}", fontSize = 11.5.sp, color = c.textSecondary)
                    }
                }
            }
        }
    }
}

// =========================================================================
// SITE PROGRESS & RECORDS (Strict Per-Project View — Activities & Photos)
// =========================================================================
@Composable
fun ProjectProgressRecordsSection(
    viewModel: MainViewModel,
    project: ManagedProject,
    onOpenGallery: () -> Unit,
    onOpenNotes: () -> Unit
) {
    val c = CtecsTheme.colors
    val allActivities by viewModel.allSmartActivities.collectAsStateWithLifecycle()
    val allPhotos by viewModel.allPhotos.collectAsStateWithLifecycle()

    val activities = remember(project, allActivities) {
        allActivities.filter {
            ProjectPackageRecordCodec.matchesProjectKey(project, it.projectId) ||
                ProjectPackageRecordCodec.matchesProjectKey(project, it.projectName)
        }
    }
    val photos = remember(project, allPhotos) {
        allPhotos.filter { ProjectPackageRecordCodec.matchesProjectKey(project, it.highwayId) }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .testTag("project_progress_records_section"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)
    ) {
        item {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = c.surface),
                border = BorderStroke(1.dp, c.subtleSeparator)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceAround
                ) {
                    RecordMetric("Activities", activities.size.toString())
                    RecordMetric("Photos", photos.size.toString())
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = onOpenNotes,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                    modifier = Modifier.weight(1f).height(46.dp)
                ) {
                    Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Site Progress", fontWeight = FontWeight.Bold)
                }
                OutlinedButton(
                    onClick = onOpenGallery,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, c.subtleSeparator),
                    modifier = Modifier.weight(1f).height(46.dp)
                ) {
                    Icon(Icons.Default.PhotoLibrary, contentDescription = null, tint = c.textPrimary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Project Gallery", color = c.textPrimary, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        item { Text("Recent Site Progress Activities (${activities.size})", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = c.textPrimary) }
        if (activities.isEmpty()) {
            item { Text("No site progress activities logged for '${project.name}' yet.", fontSize = 12.sp, color = c.textSecondary) }
        } else {
            items(activities.take(25), key = { it.id }) { act ->
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = c.surface),
                    border = BorderStroke(1.dp, c.subtleSeparator),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("${act.activityLayer} • ${act.fromChainage} → ${act.toChainage} (${act.side})", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = c.textPrimary)
                        Text("${act.dateString} • ${act.workDescription.ifBlank { act.roadSection }}", fontSize = 11.5.sp, color = c.textSecondary)
                    }
                }
            }
        }
    }
}

// =========================================================================
// QC RECORDS (Dedicated Strict Per-Project Quality Control View)
// =========================================================================
@Composable
fun ProjectQcRecordsSection(
    viewModel: MainViewModel,
    project: ManagedProject,
    onOpenNotes: () -> Unit
) {
    val c = CtecsTheme.colors
    val allQc by viewModel.allQcRecords.collectAsStateWithLifecycle()

    val qcRecords = remember(project, allQc) {
        allQc.filter { ProjectPackageRecordCodec.matchesProjectKey(project, it.projectId) }
    }
    val passCount = remember(qcRecords) {
        qcRecords.count { it.status.equals("PASS", ignoreCase = true) || it.status.equals("APPROVED", ignoreCase = true) }
    }
    val otherCount = (qcRecords.size - passCount).coerceAtLeast(0)

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .testTag("project_qc_records_section"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)
    ) {
        item {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = c.surface),
                border = BorderStroke(1.dp, c.subtleSeparator)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceAround
                ) {
                    RecordMetric("Total QC", qcRecords.size.toString())
                    RecordMetric("Passed", passCount.toString())
                    RecordMetric("Open / Other", otherCount.toString())
                }
            }
        }

        item {
            Button(
                onClick = onOpenNotes,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .testTag("project_open_qc_notes_button")
            ) {
                Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Open QC & Notes", fontWeight = FontWeight.Bold)
            }
        }

        item { Text("Quality Control Records (${qcRecords.size})", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = c.textPrimary) }
        if (qcRecords.isEmpty()) {
            item { Text("No QC records saved for '${project.name}' yet.", fontSize = 12.sp, color = c.textSecondary) }
        } else {
            items(qcRecords, key = { it.id }) { qc ->
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = c.surface),
                    border = BorderStroke(1.dp, c.subtleSeparator),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("${qc.type} • ${qc.chainage} (${qc.status})", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = c.textPrimary)
                        Text("${qc.dateString} • ${qc.layer}${if (qc.remarks.isNotBlank()) " • ${qc.remarks}" else ""}", fontSize = 11.5.sp, color = c.textSecondary)
                    }
                }
            }
        }
    }
}

@Composable
private fun RecordMetric(label: String, value: String) {
    val c = CtecsTheme.colors
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = c.accent)
        Text(label, fontSize = 11.sp, color = c.textSecondary)
    }
}

// =========================================================================
// SECTION 10: PROJECT DOCUMENTS & RELATED LINKS
// =========================================================================
@Composable
fun ProjectRelatedLinksSection(
    viewModel: MainViewModel,
    project: ManagedProject
) {
    val c = CtecsTheme.colors
    val context = LocalContext.current

    var selectedCategory by remember { mutableStateOf("All") }
    var showLinkDialog by remember { mutableStateOf(false) }
    var editingLink by remember { mutableStateOf<ProjectRelatedLink?>(null) }
    var linkPendingDelete by remember { mutableStateOf<ProjectRelatedLink?>(null) }

    val filteredLinks = remember(project.relatedLinks, selectedCategory) {
        if (selectedCategory == "All") project.relatedLinks
        else project.relatedLinks.filter { it.category.equals(selectedCategory, ignoreCase = true) }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .testTag("project_links_section"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)
    ) {
        item {
            Button(
                onClick = {
                    editingLink = null
                    showLinkDialog = true
                },
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("add_project_link_button")
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Add Document / Related Link", fontWeight = FontWeight.Bold)
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                (listOf("All") + ProjectRelatedLink.CATEGORY_PRESETS).forEach { cat ->
                    val selected = selectedCategory == cat
                    FilterChip(
                        selected = selected,
                        onClick = { selectedCategory = cat },
                        label = { Text(cat, fontSize = 11.sp) },
                        border = null,
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = c.accent.copy(alpha = 0.18f),
                            selectedLabelColor = c.accent,
                            containerColor = c.surface,
                            labelColor = c.textSecondary
                        )
                    )
                }
            }
        }

        if (filteredLinks.isEmpty()) {
            item {
                Text(
                    text = "No links saved in this category yet. Store Drawings, DPR folders, QC sheets, Site Instructions, or Contract links here.",
                    fontSize = 12.5.sp,
                    color = c.textSecondary
                )
            }
        } else {
            items(filteredLinks, key = { it.id }) { link ->
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = c.surface),
                    border = BorderStroke(1.dp, c.subtleSeparator),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("project_link_card_${link.id}")
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(link.title, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = c.textPrimary, modifier = Modifier.weight(1f))
                            Surface(shape = RoundedCornerShape(8.dp), color = c.accent.copy(alpha = 0.14f)) {
                                Text(link.category, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = c.accent, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
                            }
                        }
                        Text(link.url, fontSize = 11.5.sp, color = c.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (link.description.isNotBlank()) {
                            Text(link.description, fontSize = 12.sp, color = c.textSecondary)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val normalized = if (link.url.startsWith("http://") || link.url.startsWith("https://")) {
                                        link.url
                                    } else {
                                        "https://${link.url}"
                                    }
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(normalized)))
                                    }.onFailure {
                                        viewModel.showError("Unable to open link: ${link.url}")
                                    }
                                },
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                modifier = Modifier.defaultMinSize(minHeight = 36.dp)
                            ) {
                                Icon(Icons.Default.OpenInNew, contentDescription = null, modifier = Modifier.size(14.dp), tint = c.accent)
                                Spacer(Modifier.width(4.dp))
                                Text("Open Link", fontSize = 11.5.sp, color = c.accent, fontWeight = FontWeight.SemiBold)
                            }
                            Row {
                                IconButton(onClick = {
                                    editingLink = link
                                    showLinkDialog = true
                                }) {
                                    Icon(Icons.Default.Edit, contentDescription = "Edit link", tint = c.textSecondary, modifier = Modifier.size(18.dp))
                                }
                                IconButton(onClick = { linkPendingDelete = link }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete link", tint = c.error, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showLinkDialog) {
        ProjectLinkCreateEditDialog(
            existing = editingLink,
            onDismiss = { showLinkDialog = false },
            onSave = { link ->
                viewModel.upsertProjectRelatedLink(project.id, link)
                showLinkDialog = false
            }
        )
    }

    linkPendingDelete?.let { target ->
        val dialogColors = rememberDialogColors()
        AlertDialog(
            onDismissRequest = { linkPendingDelete = null },
            shape = dialogColors.shape,
            containerColor = dialogColors.containerColor,
            title = { Text("Delete Link?", fontWeight = FontWeight.Bold, color = dialogColors.titleColor) },
            text = { Text("Remove '${target.title}' from '${project.name}'?", color = dialogColors.textSecondaryColor) },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteProjectRelatedLink(project.id, target.id)
                    linkPendingDelete = null
                }) { Text("Delete", color = c.error, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { linkPendingDelete = null }) { Text("Cancel", color = dialogColors.textSecondaryColor) }
            }
        )
    }
}

@Composable
private fun ProjectLinkCreateEditDialog(
    existing: ProjectRelatedLink?,
    onDismiss: () -> Unit,
    onSave: (ProjectRelatedLink) -> Unit
) {
    val c = CtecsTheme.colors
    val dialogColors = rememberDialogColors()
    var title by remember(existing) { mutableStateOf(existing?.title.orEmpty()) }
    var url by remember(existing) { mutableStateOf(existing?.url.orEmpty()) }
    var category by remember(existing) { mutableStateOf(existing?.category ?: "Drawings") }
    var description by remember(existing) { mutableStateOf(existing?.description.orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = dialogColors.shape,
        containerColor = dialogColors.containerColor,
        title = { Text(if (existing == null) "Add Related Link" else "Edit Related Link", fontWeight = FontWeight.Bold, color = dialogColors.titleColor) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ProjectField("Link Title *", title, { title = it }, "dialog_link_title")
                ProjectField("URL *", url, { url = it }, "dialog_link_url")
                Text("Category", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ProjectRelatedLink.CATEGORY_PRESETS.forEach { preset ->
                        FilterChip(
                            selected = category == preset,
                            onClick = { category = preset },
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
                ProjectField("Description", description, { description = it }, "dialog_link_desc", singleLine = false)
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (title.trim().isNotEmpty() && url.trim().isNotEmpty()) {
                        val updated = (existing ?: ProjectRelatedLink(title = title.trim(), url = url.trim())).copy(
                            title = title.trim(),
                            url = url.trim(),
                            category = category,
                            description = description.trim()
                        )
                        onSave(updated)
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                modifier = Modifier.testTag("dialog_save_link_button")
            ) { Text("Save", fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = dialogColors.textSecondaryColor) }
        }
    )
}

// =========================================================================
// SECTION 11: EXPORT PROJECT (Complete ZIP Package - Project Settings ONLY)
// =========================================================================
@Composable
fun ProjectExportSection(
    viewModel: MainViewModel,
    project: ManagedProject,
    kmzCount: Int,
    recordsCount: Int
) {
    val c = CtecsTheme.colors
    val isBusy by viewModel.isProjectBackupBusy.collectAsStateWithLifecycle()
    val progress by viewModel.projectBackupProgress.collectAsStateWithLifecycle()
    val statusMsg by viewModel.projectBackupStatusMessage.collectAsStateWithLifecycle()
    val lastReport by viewModel.lastProjectExportReport.collectAsStateWithLifecycle()

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri: Uri? ->
        if (uri != null) {
            viewModel.exportManagedProjectToUri(project.id, uri)
        }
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
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Complete Project Backup (.zip)", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = c.textPrimary)
                Text(
                    text = "Exports '${project.name}' as a self-contained, SHA-256 verified ZIP package including project metadata, $kmzCount original KMZ/KML file(s), ${project.calibrations.size} calibration reference(s) with history, ${project.savedRoutes.size} route(s), GPS/Direction/Camera settings, $recordsCount project record(s), and ${project.relatedLinks.size} related link(s).",
                    fontSize = 12.sp,
                    color = c.textSecondary
                )
                Button(
                    onClick = {
                        val fileName = viewModel.projectPackageBackupManager.buildDefaultExportFileName(project)
                        exportLauncher.launch(fileName)
                    },
                    enabled = !isBusy,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("project_export_zip_button")
                ) {
                    Icon(Icons.Default.FolderZip, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (isBusy) "Exporting Package..." else "Export Project (.zip)", fontWeight = FontWeight.Bold)
                }

                if (isBusy) {
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0f, 1f) },
                        color = c.accent,
                        modifier = Modifier.fillMaxWidth().height(4.dp)
                    )
                    statusMsg?.let { Text(it, fontSize = 11.5.sp, color = c.accent) }
                }
            }
        }

        lastReport?.takeIf { it.projectId == project.id }?.let { report ->
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = c.success.copy(alpha = 0.1f)),
                border = BorderStroke(1.dp, c.success.copy(alpha = 0.4f))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = c.success, modifier = Modifier.size(18.dp))
                        Text("Export Complete", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = c.success)
                    }
                    Text("File: ${report.fileName} (${report.totalBytes / 1024} KB)", fontSize = 12.sp, color = c.textPrimary)
                    Text(
                        text = "SHA-256 verified entries: ${report.entryChecksumsCount} • Alignments: ${report.counts.alignments} • Calibrations: ${report.counts.calibrations} • Routes: ${report.counts.routes} • Records: ${report.counts.totalRecords} • Links: ${report.counts.links}",
                        fontSize = 11.5.sp,
                        color = c.textSecondary
                    )
                    if (report.warnings.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        report.warnings.forEach { w ->
                            Text("Warning: $w", fontSize = 11.sp, color = c.warning)
                        }
                    }
                }
            }
        }
    }
}

// =========================================================================
// SECTION 12: IMPORT PROJECT (Validation, Conflict Handling & Restore)
// =========================================================================
@Composable
fun ProjectImportSection(
    viewModel: MainViewModel
) {
    val c = CtecsTheme.colors
    val context = LocalContext.current
    val isBusy by viewModel.isProjectBackupBusy.collectAsStateWithLifecycle()
    val progress by viewModel.projectBackupProgress.collectAsStateWithLifecycle()
    val statusMsg by viewModel.projectBackupStatusMessage.collectAsStateWithLifecycle()
    val preview by viewModel.pendingProjectImportPreview.collectAsStateWithLifecycle()
    val lastReport by viewModel.lastProjectImportReport.collectAsStateWithLifecycle()

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            val label = resolveFileName(context, uri)
            viewModel.inspectProjectBackupUri(uri, label)
        }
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
            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Import Project Package (.zip)", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = c.textPrimary)
                Text(
                    text = "Validates package format, manifest, SHA-256 file checksums, and KMZ/KML geometry before restoring. Supports Import as New Project or Update Existing Project with conflict protection and automatic rollback on error.",
                    fontSize = 12.sp,
                    color = c.textSecondary
                )
                Button(
                    onClick = { importLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*")) },
                    enabled = !isBusy,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("project_import_zip_button")
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (isBusy) "Processing..." else "Select Project Backup (.zip)", fontWeight = FontWeight.Bold)
                }

                if (isBusy) {
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0f, 1f) },
                        color = c.accent,
                        modifier = Modifier.fillMaxWidth().height(4.dp)
                    )
                    statusMsg?.let { Text(it, fontSize = 11.5.sp, color = c.accent) }
                }
            }
        }

        // Inspection Preview Card
        preview?.let { p ->
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = c.surface),
                border = BorderStroke(1.5.dp, if (p.canImport) c.accent else c.error),
                modifier = Modifier.testTag("project_import_preview_card")
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(
                            imageVector = if (p.canImport) Icons.Default.CheckCircle else Icons.Default.Error,
                            contentDescription = null,
                            tint = if (p.canImport) c.success else c.error,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = if (p.canImport) "Package Verified: ${p.projectName}" else "Package Validation Failed",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = c.textPrimary
                        )
                    }

                    Text(
                        text = "Code: ${p.projectCode.ifBlank { p.projectId }} • Highway: ${p.highwayName} • Export v${p.formatVersion}",
                        fontSize = 12.sp,
                        color = c.textSecondary
                    )
                    Text(
                        text = "Checksums: ${if (p.checksumsVerified) "Verified" else "Failed"} • KMZ/KML: ${if (p.kmzFilesValidated) "Valid" else "Failed"}",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (p.checksumsVerified && p.kmzFilesValidated) c.success else c.error
                    )
                    Text(
                        text = "Contents: ${p.counts.alignments} alignment(s), ${p.counts.calibrations} calibration(s), ${p.counts.routes} route(s), ${p.counts.totalRecords} record(s), ${p.counts.links} link(s), ${p.counts.attachments} attachment(s)",
                        fontSize = 11.5.sp,
                        color = c.textSecondary
                    )

                    if (p.errors.isNotEmpty()) {
                        p.errors.forEach { err ->
                            Text("Error: $err", fontSize = 11.5.sp, color = c.error)
                        }
                    }
                    if (p.warnings.isNotEmpty()) {
                        p.warnings.forEach { w ->
                            Text("Warning: $w", fontSize = 11.sp, color = c.warning)
                        }
                    }

                    if (p.hasProjectIdConflict && p.canImport) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = c.warning.copy(alpha = 0.14f)
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Default.Warning, contentDescription = null, tint = c.warning, modifier = Modifier.size(18.dp))
                                Text(
                                    text = "Project ID conflict with existing '${p.existingConflictingProjectName}'. Choose Import as New or Update Existing below.",
                                    fontSize = 11.5.sp,
                                    color = c.textPrimary
                                )
                            }
                        }
                    }

                    if (p.canImport) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { viewModel.confirmProjectImport(ProjectImportConflictMode.IMPORT_AS_NEW) },
                                enabled = !isBusy,
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp)
                                    .testTag("confirm_import_as_new_button")
                            ) {
                                Text("Import as New", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                            if (p.hasProjectIdConflict) {
                                OutlinedButton(
                                    onClick = { viewModel.confirmProjectImport(ProjectImportConflictMode.UPDATE_EXISTING) },
                                    enabled = !isBusy,
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, c.warning),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(44.dp)
                                        .testTag("confirm_import_update_existing_button")
                                ) {
                                    Text("Update Existing", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = c.warning)
                                }
                            }
                        }
                    }
                    TextButton(
                        onClick = { viewModel.dismissProjectImportPreview() },
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text("Dismiss", color = c.textSecondary)
                    }
                }
            }
        }

        // Completion Report Card
        lastReport?.let { rep ->
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (rep.success) c.success.copy(alpha = 0.1f) else c.error.copy(alpha = 0.1f)
                ),
                border = BorderStroke(1.dp, if (rep.success) c.success.copy(alpha = 0.4f) else c.error.copy(alpha = 0.4f))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = if (rep.success) "Import Completed: ${rep.restoredProjectName}" else "Import Rolled Back / Failed",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (rep.success) c.success else c.error
                    )
                    if (rep.success) {
                        Text(
                            text = "Restored ${rep.restoredCounts.alignments} alignment(s), ${rep.restoredCounts.calibrations} calibration(s), ${rep.restoredCounts.routes} route(s), ${rep.restoredCounts.totalRecords} record(s), ${rep.restoredCounts.links} link(s)." +
                                if (rep.skippedDuplicates > 0) " Skipped ${rep.skippedDuplicates} duplicate record(s)." else "",
                            fontSize = 12.sp,
                            color = c.textPrimary
                        )
                        Button(
                            onClick = {
                                viewModel.activateManagedProject(rep.restoredProjectId)
                                viewModel.openProjectDashboard(rep.restoredProjectId)
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                            modifier = Modifier.fillMaxWidth().height(42.dp)
                        ) {
                            Text("Activate & Open Restored Project", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    } else {
                        Text(rep.errorMessage ?: "Unknown import failure", fontSize = 12.sp, color = c.error)
                    }
                }
            }
        }
    }
}
