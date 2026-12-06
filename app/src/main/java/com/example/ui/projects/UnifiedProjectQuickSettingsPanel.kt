package com.example.ui.projects

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.model.ManagedProject
import com.example.model.ProjectCameraConfig
import com.example.model.ProjectProfile
import com.example.model.RoadSide
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.ctecsBorderlessInputColors

private val QUICK_SETTINGS_ROAD_SIDES = listOf("RHS", "LHS", "BHS", "MEDIAN", "NONE")
private val QUICK_SETTINGS_SEPARATORS = listOf("|", "||", "•", "/")

/**
 * Single Unified Project Quick Settings & Camera Configuration panel.
 * Combines editable Timestamp Metadata (Project ID, Work Type, Stretch Name, Nature of Work,
 * Field Separator, show/hide toggles, Live Timestamp Preview) with all Camera Overrides
 * under an expandable "More Settings" drawer.
 */
@Composable
fun UnifiedProjectQuickSettingsPanel(
    project: ManagedProject,
    liveChainageFormatted: String? = null,
    isProjectIdAvailable: (String) -> Boolean = { true },
    onAutoSave: (ManagedProject, Boolean) -> Unit,
    onUseDefaults: (ManagedProject) -> Unit,
    onDone: (ManagedProject) -> Unit,
    onOpenAllProjects: (() -> Unit)? = null,
    onActivateProject: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    val cfg = project.cameraConfig

    var projectCodeDraft by remember(project.id) { mutableStateOf(project.projectCode.ifBlank { project.id }) }
    var workTypeDraft by remember(project.id) { mutableStateOf(project.workType.ifBlank { cfg.defaultWorkType }) }
    var stretchDraft by remember(project.id) { mutableStateOf(project.location) }
    var natureDraft by remember(project.id) { mutableStateOf(project.natureOfWork) }
    var separatorDraft by remember(project.id) { mutableStateOf(cfg.separator) }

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

    var showMoreSettings by rememberSaveable(project.id) { mutableStateOf(false) }
    var lastEmittedProject by remember(project.id) { mutableStateOf<ManagedProject?>(null) }

    // Keep local draft synced only on genuine external changes (never clobbering active typing/cursor)
    LaunchedEffect(project) {
        val last = lastEmittedProject
        if (last == null) return@LaunchedEffect
        val incomingCode = project.projectCode.ifBlank { project.id }
        val lastCode = last.projectCode.ifBlank { last.id }
        if (incomingCode != lastCode) projectCodeDraft = incomingCode
        val incomingWork = project.workType.ifBlank { project.cameraConfig.defaultWorkType }
        val lastWork = last.workType.ifBlank { last.cameraConfig.defaultWorkType }
        if (incomingWork != lastWork) workTypeDraft = incomingWork
        if (project.location.trim() != last.location.trim()) stretchDraft = project.location
        if (project.natureOfWork.trim() != last.natureOfWork.trim()) natureDraft = project.natureOfWork
        if (project.cameraConfig.separator != last.cameraConfig.separator) separatorDraft = project.cameraConfig.separator
        if (project.cameraConfig.showProjectInfo != last.cameraConfig.showProjectInfo) showProjectInfo = project.cameraConfig.showProjectInfo
        if (project.cameraConfig.showChainage != last.cameraConfig.showChainage) showChainage = project.cameraConfig.showChainage
        if (project.cameraConfig.showTimestampProjectId != last.cameraConfig.showTimestampProjectId) showTimestampProjectId = project.cameraConfig.showTimestampProjectId
        if (project.cameraConfig.showTimestampWorkType != last.cameraConfig.showTimestampWorkType) showTimestampWorkType = project.cameraConfig.showTimestampWorkType
        if (project.cameraConfig.showTimestampStretchName != last.cameraConfig.showTimestampStretchName) showTimestampStretchName = project.cameraConfig.showTimestampStretchName
        if (project.cameraConfig.showTimestampNatureOfWork != last.cameraConfig.showTimestampNatureOfWork) showTimestampNatureOfWork = project.cameraConfig.showTimestampNatureOfWork
        if (project.cameraConfig.defaultRoadSide != last.cameraConfig.defaultRoadSide) defaultRoadSide = project.cameraConfig.defaultRoadSide
        if (project.cameraConfig.defaultLane.trim() != last.cameraConfig.defaultLane.trim()) defaultLane = project.cameraConfig.defaultLane
        if (project.cameraConfig.defaultActivity.trim() != last.cameraConfig.defaultActivity.trim()) defaultActivity = project.cameraConfig.defaultActivity
        if (project.cameraConfig.defaultSubActivity.trim() != last.cameraConfig.defaultSubActivity.trim()) defaultSubActivity = project.cameraConfig.defaultSubActivity
        if (project.cameraConfig.customDescription.trim() != last.cameraConfig.customDescription.trim()) customDescription = project.cameraConfig.customDescription
    }

    val idValidationError = remember(projectCodeDraft, project.id) {
        val trimmed = projectCodeDraft.trim()
        when {
            trimmed.isEmpty() -> "Project ID cannot be empty"
            !isProjectIdAvailable(trimmed) -> "Project ID '$trimmed' is already in use"
            else -> null
        }
    }

    fun buildUpdatedProject(): ManagedProject {
        val cleanCode = projectCodeDraft.trim().takeIf {
            it.isNotEmpty() && isProjectIdAvailable(it)
        } ?: project.projectCode.ifBlank { project.id }
        val cleanWorkType = workTypeDraft.trim()
        val shortWorkType = if (cleanWorkType.isNotEmpty()) {
            ManagedProject.shortWorkTypeTag(cleanWorkType)
        } else {
            ""
        }
        return project.copy(
            projectCode = cleanCode,
            location = stretchDraft.trim(),
            workType = cleanWorkType,
            natureOfWork = natureDraft.trim(),
            cameraConfig = project.cameraConfig.copy(
                showProjectInfo = showProjectInfo,
                showChainage = showChainage,
                showTimestampProjectId = showTimestampProjectId,
                showTimestampWorkType = showTimestampWorkType,
                showTimestampStretchName = showTimestampStretchName,
                showTimestampNatureOfWork = showTimestampNatureOfWork,
                defaultRoadSide = defaultRoadSide,
                defaultLane = defaultLane.trim(),
                defaultWorkType = shortWorkType,
                defaultActivity = defaultActivity.trim(),
                defaultSubActivity = defaultSubActivity.trim(),
                customDescription = customDescription.trim(),
                separator = separatorDraft.ifBlank { "||" }
            )
        )
    }

    fun emitAutoSave(roadSideChanged: Boolean = false) {
        val built = buildUpdatedProject()
        lastEmittedProject = built
        onAutoSave(built, roadSideChanged)
    }

    // Live Timestamp Preview synchronized immediately with current edits & toggles
    val previewSampleChainage = liveChainageFormatted
        ?.takeIf { it.isNotBlank() && it != "--+---" && it != "NO KMZ" }
        ?: "168+100"

    val previewPair = remember(
        project.id,
        project.name,
        projectCodeDraft,
        workTypeDraft,
        stretchDraft,
        natureDraft,
        separatorDraft,
        showProjectInfo,
        showChainage,
        showTimestampProjectId,
        showTimestampWorkType,
        showTimestampStretchName,
        showTimestampNatureOfWork,
        defaultRoadSide,
        defaultLane,
        defaultActivity,
        defaultSubActivity,
        customDescription,
        previewSampleChainage
    ) {
        val effectiveCode = projectCodeDraft.trim().ifBlank { project.projectCode.ifBlank { project.id } }
        val effectiveSide = defaultRoadSide.takeUnless { it.equals("NONE", ignoreCase = true) }
        val profile = ProjectProfile(
            projectId = effectiveCode,
            highwayId = project.name,
            packageSection = stretchDraft.trim(),
            workType = workTypeDraft.trim(),
            natureOfWork = natureDraft.trim(),
            roadSide = RoadSide.fromString(defaultRoadSide),
            lane = defaultLane.trim(),
            activity = defaultActivity.trim(),
            subActivity = defaultSubActivity.trim(),
            customDescription = customDescription.trim(),
            separator = separatorDraft.ifBlank { "||" }
        )
        val line1 = if (showProjectInfo || showChainage) {
            profile.buildHighwayText(
                chainageFormatted = if (showChainage) previewSampleChainage else "",
                includeProjectName = showProjectInfo,
                sideOverride = effectiveSide,
                useSideOverride = true,
                includeProjectId = showTimestampProjectId,
                includeWorkType = showTimestampWorkType,
                includeStretchName = showTimestampStretchName,
                includeNatureOfWork = showTimestampNatureOfWork
            )
        } else {
            ""
        }
        val line2 = if (showProjectInfo || showChainage) profile.getCustomCommentLine().orEmpty() else ""
        line1 to line2
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("unified_project_quick_settings_panel"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // 1. Compact Header: Project Name, ID & Active Status (+ optional All Projects shortcut)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("quick_settings_header"),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = project.name,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = c.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("quick_settings_project_name")
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = projectCodeDraft.trim().ifBlank { project.projectCode.ifBlank { project.id } },
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = c.accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("quick_settings_project_id_badge")
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (project.isActive) c.success.copy(alpha = 0.16f) else c.secondarySurface,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .then(
                                if (!project.isActive && onActivateProject != null) {
                                    Modifier.clickable(onClick = onActivateProject)
                                } else {
                                    Modifier
                                }
                            )
                            .testTag("quick_settings_status_badge")
                    ) {
                        Text(
                            text = if (project.isActive) "ACTIVE" else "INACTIVE",
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (project.isActive) c.success else c.textSecondary,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            if (onOpenAllProjects != null) {
                OutlinedButton(
                    onClick = {
                        onAutoSave(buildUpdatedProject(), false)
                        onOpenAllProjects()
                    },
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, c.subtleSeparator),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    modifier = Modifier
                        .height(34.dp)
                        .testTag("quick_settings_all_projects_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.FolderOpen,
                        contentDescription = "All Projects",
                        tint = c.accent,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text("Projects", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
                }
            }
        }

        // 2. Live Timestamp Preview
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = c.background,
            border = BorderStroke(1.dp, c.subtleSeparator),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("quick_settings_live_preview")
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = previewPair.first.ifBlank { "Stamp hidden" },
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    color = if (previewPair.first.isNotBlank()) c.textPrimary else c.textMuted,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("quick_settings_preview_text")
                )
                if (previewPair.second.isNotBlank()) {
                    Text(
                        text = previewPair.second,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Medium,
                        color = c.accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("quick_settings_preview_custom_tag")
                    )
                }
            }
        }

        // 3. Scrollable Quick Settings & Expandable More Settings Body
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Core Editable Metadata Fields with Unified Show/Hide Switches
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = c.surface,
                border = BorderStroke(1.dp, c.subtleSeparator),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    EditableMetadataSwitchRow(
                        label = "Project ID",
                        value = projectCodeDraft,
                        checked = showTimestampProjectId,
                        onValueChange = {
                            projectCodeDraft = it
                            emitAutoSave(false)
                        },
                        onCheckedChange = {
                            showTimestampProjectId = it
                            emitAutoSave(false)
                        },
                        inputTag = "quick_settings_input_project_id",
                        switchTag = "quick_settings_switch_project_id"
                    )
                    if (idValidationError != null) {
                        Text(
                            text = idValidationError,
                            fontSize = 10.5.sp,
                            color = c.error,
                            modifier = Modifier.padding(start = 4.dp)
                        )
                    }

                    EditableMetadataSwitchRow(
                        label = "Work Type",
                        value = workTypeDraft,
                        checked = showTimestampWorkType,
                        onValueChange = {
                            workTypeDraft = it
                            emitAutoSave(false)
                        },
                        onCheckedChange = {
                            showTimestampWorkType = it
                            emitAutoSave(false)
                        },
                        inputTag = "quick_settings_input_work_type",
                        switchTag = "quick_settings_switch_work_type"
                    )

                    EditableMetadataSwitchRow(
                        label = "Stretch Name",
                        value = stretchDraft,
                        checked = showTimestampStretchName,
                        onValueChange = {
                            stretchDraft = it
                            emitAutoSave(false)
                        },
                        onCheckedChange = {
                            showTimestampStretchName = it
                            emitAutoSave(false)
                        },
                        inputTag = "quick_settings_input_stretch_name",
                        switchTag = "quick_settings_switch_stretch_name"
                    )

                    EditableMetadataSwitchRow(
                        label = "Nature of Work",
                        value = natureDraft,
                        checked = showTimestampNatureOfWork,
                        onValueChange = {
                            natureDraft = it
                            emitAutoSave(false)
                        },
                        onCheckedChange = {
                            showTimestampNatureOfWork = it
                            emitAutoSave(false)
                        },
                        inputTag = "quick_settings_input_nature_of_work",
                        switchTag = "quick_settings_switch_nature_of_work"
                    )
                }
            }

            // Frequently Used Controls: Road Side & Field Separator
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = c.surface,
                border = BorderStroke(1.dp, c.subtleSeparator),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Road Side",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = c.textPrimary
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        QUICK_SETTINGS_ROAD_SIDES.forEach { side ->
                            val selected = defaultRoadSide.equals(side, ignoreCase = true)
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    defaultRoadSide = side
                                    emitAutoSave(true)
                                },
                                label = {
                                    Text(
                                        text = side,
                                        fontSize = 11.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                    )
                                },
                                border = null,
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = c.accent.copy(alpha = 0.18f),
                                    selectedLabelColor = c.accent,
                                    containerColor = c.secondarySurface,
                                    labelColor = c.textSecondary
                                ),
                                modifier = Modifier.testTag("quick_settings_side_${side.lowercase()}")
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = separatorDraft,
                            onValueChange = {
                                separatorDraft = it
                                emitAutoSave(false)
                            },
                            label = { Text("Field Separator", fontSize = 11.5.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(10.dp),
                            colors = ctecsBorderlessInputColors(containerColor = c.background, accentColor = c.accent),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("quick_settings_input_separator")
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            QUICK_SETTINGS_SEPARATORS.forEach { sepPreset ->
                                val selected = separatorDraft == sepPreset
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = if (selected) c.accent.copy(alpha = 0.18f) else c.secondarySurface,
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 34.dp, minHeight = 36.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            separatorDraft = sepPreset
                                            emitAutoSave(false)
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center
                                    ) {
                                        Text(
                                            text = sepPreset,
                                            fontSize = 12.sp,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.Bold,
                                            color = if (selected) c.accent else c.textPrimary
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 4. Expandable "More Settings" Section (Advanced Camera Overrides)
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = c.surface,
                border = BorderStroke(1.dp, c.subtleSeparator),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    val arrowRotation by animateFloatAsState(
                        targetValue = if (showMoreSettings) 180f else 0f,
                        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
                        label = "more_settings_chevron"
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 46.dp)
                            .clickable { showMoreSettings = !showMoreSettings }
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                            .testTag("quick_settings_more_settings_toggle"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Tune,
                                contentDescription = null,
                                tint = c.accent,
                                modifier = Modifier.size(17.dp)
                            )
                            Text(
                                text = "More Settings",
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = c.textPrimary
                            )
                        }
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = if (showMoreSettings) "Collapse More Settings" else "Expand More Settings",
                            tint = c.textSecondary,
                            modifier = Modifier
                                .size(20.dp)
                                .rotate(arrowRotation)
                        )
                    }

                    AnimatedVisibility(
                        visible = showMoreSettings,
                        enter = fadeIn(tween(150)) + expandVertically(tween(180)),
                        exit = fadeOut(tween(120)) + shrinkVertically(tween(150))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 12.dp, end = 12.dp, bottom = 10.dp)
                                .testTag("quick_settings_more_settings_content"),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            HorizontalDivider(thickness = 1.dp, color = c.subtleSeparator)

                            CompactQuickSwitchRow(
                                title = "Show Project Info",
                                checked = showProjectInfo,
                                onCheckedChange = {
                                    showProjectInfo = it
                                    emitAutoSave(false)
                                },
                                testTag = "quick_settings_switch_show_project_info"
                            )
                            CompactQuickSwitchRow(
                                title = "Show Chainage Stamp",
                                checked = showChainage,
                                onCheckedChange = {
                                    showChainage = it
                                    emitAutoSave(false)
                                },
                                testTag = "quick_settings_switch_show_chainage"
                            )

                            CompactOverrideField(
                                label = "Lane Override",
                                value = defaultLane,
                                onValueChange = {
                                    defaultLane = it
                                    emitAutoSave(false)
                                },
                                testTag = "quick_settings_input_lane"
                            )
                            CompactOverrideField(
                                label = "Activity Override",
                                value = defaultActivity,
                                onValueChange = {
                                    defaultActivity = it
                                    emitAutoSave(false)
                                },
                                testTag = "quick_settings_input_activity"
                            )
                            CompactOverrideField(
                                label = "Sub-Activity Override",
                                value = defaultSubActivity,
                                onValueChange = {
                                    defaultSubActivity = it
                                    emitAutoSave(false)
                                },
                                testTag = "quick_settings_input_sub_activity"
                            )
                            CompactOverrideField(
                                label = "Custom Tag / Description",
                                value = customDescription,
                                onValueChange = {
                                    customDescription = it
                                    emitAutoSave(false)
                                },
                                testTag = "quick_settings_input_custom_tag"
                            )
                        }
                    }
                }
            }
        }

        // 5. Bottom Controls: Use Defaults & Done
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = {
                    val currentWork = workTypeDraft.trim().ifBlank { project.workType }
                    val defaults = ProjectCameraConfig(
                        defaultWorkType = if (currentWork.isNotBlank()) {
                            ManagedProject.shortWorkTypeTag(currentWork)
                        } else {
                            ""
                        }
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
                    separatorDraft = defaults.separator
                    val resetProject = buildUpdatedProject().copy(cameraConfig = defaults)
                    lastEmittedProject = resetProject
                    onUseDefaults(resetProject)
                },
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, c.subtleSeparator),
                modifier = Modifier
                    .weight(0.95f)
                    .height(42.dp)
                    .testTag("quick_settings_use_defaults_button")
            ) {
                Text("Use Defaults", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
            }

            Button(
                onClick = {
                    val finalProject = buildUpdatedProject()
                    lastEmittedProject = finalProject
                    onDone(finalProject)
                },
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                modifier = Modifier
                    .weight(1.05f)
                    .height(42.dp)
                    .testTag("quick_settings_done_button")
            ) {
                Text("Done", fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/**
 * Responsive modal dialog hosting [UnifiedProjectQuickSettingsPanel] from the Home Screen
 * (Home -> Tap Active Project -> Unified Quick Settings -> Edit -> Done).
 */
@Composable
fun ProjectQuickSettingsDialog(
    project: ManagedProject,
    liveChainageFormatted: String? = null,
    isProjectIdAvailable: (String) -> Boolean = { true },
    onAutoSave: (ManagedProject, Boolean) -> Unit,
    onUseDefaults: (ManagedProject) -> Unit,
    onDone: (ManagedProject) -> Unit,
    onOpenAllProjects: () -> Unit,
    onDismiss: () -> Unit
) {
    val c = CtecsTheme.colors
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = c.surface,
            border = BorderStroke(1.dp, c.subtleSeparator),
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .widthIn(max = 520.dp)
                .heightIn(max = 720.dp)
                .testTag("project_quick_settings_dialog")
        ) {
            UnifiedProjectQuickSettingsPanel(
                project = project,
                liveChainageFormatted = liveChainageFormatted,
                isProjectIdAvailable = isProjectIdAvailable,
                onAutoSave = onAutoSave,
                onUseDefaults = onUseDefaults,
                onDone = onDone,
                onOpenAllProjects = onOpenAllProjects,
                modifier = Modifier.padding(14.dp)
            )
        }
    }
}

@Composable
private fun EditableMetadataSwitchRow(
    label: String,
    value: String,
    checked: Boolean,
    onValueChange: (String) -> Unit,
    onCheckedChange: (Boolean) -> Unit,
    inputTag: String,
    switchTag: String
) {
    val c = CtecsTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = { Text(label, fontSize = 11.5.sp) },
            placeholder = { Text("Not set", fontSize = 12.sp, color = c.textMuted) },
            singleLine = true,
            shape = RoundedCornerShape(10.dp),
            colors = ctecsBorderlessInputColors(containerColor = c.background, accentColor = c.accent),
            modifier = Modifier
                .weight(1f)
                .testTag(inputTag)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = c.onAccent,
                checkedTrackColor = c.accent
            ),
            modifier = Modifier
                .scale(0.86f)
                .testTag(switchTag)
        )
    }
}

@Composable
private fun CompactQuickSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    val c = CtecsTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 40.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 2.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            color = c.textPrimary,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = c.onAccent,
                checkedTrackColor = c.accent
            ),
            modifier = Modifier
                .scale(0.84f)
                .testTag(testTag)
        )
    }
}

@Composable
private fun CompactOverrideField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    testTag: String
) {
    val c = CtecsTheme.colors
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label, fontSize = 11.5.sp) },
        singleLine = true,
        shape = RoundedCornerShape(10.dp),
        colors = ctecsBorderlessInputColors(containerColor = c.background, accentColor = c.accent),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag)
    )
}
