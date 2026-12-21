package com.example.ui.projects

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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
 * Ultra-minimal, compact Project Configuration Popup opened from the Home Page.
 *
 * Keeps ONLY the 8 essential fields in a clean two-column borderless AMOLED layout:
 * - Row 1: Project ID (required dropdown + custom) | Work Type (required dropdown + custom)
 * - Row 2: Stretch Name (optional input)           | Nature of Work (required dropdown + custom)
 * - Row 3: Road Side segmented selector            (RHS | LHS | BHS | MEDIAN | NONE)
 * - Row 4: Lane (optional dropdown + custom)       | Activity (optional searchable dropdown + custom)
 * - Row 5: Sub-Activity (optional compact input)
 * - Bottom: Use Defaults | Done
 *
 * Preserves all underlying stored configuration, validation, auto-save, defaults, and custom entries
 * without exposing a separate "More Settings" section.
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
    val popupBg = if (c.isDark) Color(0xFF090C13) else c.surface

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = popupBg,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .widthIn(max = 460.dp)
                .heightIn(max = 640.dp)
                .testTag("project_quick_settings_dialog")
        ) {
            CompactProjectConfigurationPopupContent(
                project = project,
                isProjectIdAvailable = isProjectIdAvailable,
                onAutoSave = onAutoSave,
                onUseDefaults = onUseDefaults,
                onDone = onDone,
                onOpenAllProjects = onOpenAllProjects,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
            )
        }
    }
}

@Composable
private fun CompactProjectConfigurationPopupContent(
    project: ManagedProject,
    isProjectIdAvailable: (String) -> Boolean,
    onAutoSave: (ManagedProject, Boolean) -> Unit,
    onUseDefaults: (ManagedProject) -> Unit,
    onDone: (ManagedProject) -> Unit,
    onOpenAllProjects: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    val cfg = project.cameraConfig

    var projectCodeDraft by remember(project.id) { mutableStateOf(project.projectCode.ifBlank { project.id }) }
    var workTypeDraft by remember(project.id) { mutableStateOf(project.workType.ifBlank { cfg.defaultWorkType }) }
    var stretchDraft by remember(project.id) { mutableStateOf(project.location) }
    var natureDraft by remember(project.id) { mutableStateOf(project.natureOfWork) }
    var defaultRoadSide by remember(project.id) { mutableStateOf(cfg.defaultRoadSide.ifBlank { "NONE" }) }
    var defaultLane by remember(project.id) { mutableStateOf(cfg.defaultLane.ifBlank { "NONE" }) }
    var defaultActivity by remember(project.id) { mutableStateOf(cfg.defaultActivity.ifBlank { "NONE" }) }
    var defaultSubActivity by remember(project.id) { mutableStateOf(cfg.defaultSubActivity) }

    var projectIdCustomMode by remember(project.id) { mutableStateOf(false) }
    var workTypeCustomMode by remember(project.id) { mutableStateOf(false) }
    var natureCustomMode by remember(project.id) { mutableStateOf(false) }
    var laneCustomMode by remember(project.id) { mutableStateOf(false) }
    var activityCustomMode by remember(project.id) { mutableStateOf(false) }
    var showActivityPicker by remember(project.id) { mutableStateOf(false) }
    var validationBanner by remember(project.id) { mutableStateOf<String?>(null) }
    var lastEmittedProject by remember(project.id) { mutableStateOf<ManagedProject?>(null) }

    // Keep local draft synced only on genuine external changes
    LaunchedEffect(project) {
        val last = lastEmittedProject ?: return@LaunchedEffect
        val incomingCode = project.projectCode.ifBlank { project.id }
        val lastCode = last.projectCode.ifBlank { last.id }
        if (incomingCode != lastCode) projectCodeDraft = incomingCode
        val incomingWork = project.workType.ifBlank { project.cameraConfig.defaultWorkType }
        val lastWork = last.workType.ifBlank { last.cameraConfig.defaultWorkType }
        if (incomingWork != lastWork) workTypeDraft = incomingWork
        if (project.location.trim() != last.location.trim()) stretchDraft = project.location
        if (project.natureOfWork.trim() != last.natureOfWork.trim()) natureDraft = project.natureOfWork
        if (project.cameraConfig.defaultRoadSide != last.cameraConfig.defaultRoadSide) {
            defaultRoadSide = project.cameraConfig.defaultRoadSide.ifBlank { "NONE" }
        }
        if (project.cameraConfig.defaultLane.trim() != last.cameraConfig.defaultLane.trim()) {
            defaultLane = project.cameraConfig.defaultLane.ifBlank { "NONE" }
        }
        if (project.cameraConfig.defaultActivity.trim() != last.cameraConfig.defaultActivity.trim()) {
            defaultActivity = project.cameraConfig.defaultActivity.ifBlank { "NONE" }
        }
        if (project.cameraConfig.defaultSubActivity.trim() != last.cameraConfig.defaultSubActivity.trim()) {
            defaultSubActivity = project.cameraConfig.defaultSubActivity
        }
    }

    val projectIdOptions = remember(project.id, project.projectCode, project.highwayName) {
        buildList {
            val existingCode = project.projectCode.trim()
            if (existingCode.isNotEmpty()) add(existingCode)
            val internalId = project.id.trim()
            if (internalId.isNotEmpty() && none { it.equals(internalId, ignoreCase = true) }) {
                add(internalId)
            }
            val highwayCode = project.highwayName.trim()
            if (highwayCode.isNotEmpty() && highwayCode.length <= 20 &&
                none { it.equals(highwayCode, ignoreCase = true) }
            ) {
                add(highwayCode)
            }
            add(ManagedProject.CUSTOM_OPTION_LABEL)
        }
    }

    val laneOptions = remember {
        ProjectProfile.LANE_PRESETS + ManagedProject.CUSTOM_OPTION_LABEL
    }

    val idValidationError = remember(projectCodeDraft, project.id) {
        val trimmed = projectCodeDraft.trim()
        when {
            trimmed.isEmpty() -> "Project ID is required"
            !isProjectIdAvailable(trimmed) -> "Project ID '$trimmed' is already in use"
            else -> null
        }
    }

    val workTypeValidationError = remember(workTypeDraft) {
        if (workTypeDraft.trim().isEmpty()) "Work Type is required" else null
    }

    val natureValidationError = remember(natureDraft) {
        if (natureDraft.trim().isEmpty()) "Nature of Work is required" else null
    }

    fun normalizeOptionalField(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.isEmpty() || trimmed.equals("None", ignoreCase = true)) "NONE" else trimmed
    }

    // Preserves ALL existing underlying cameraConfig settings (visibility switches, separator, custom tag) untouched
    fun buildUpdatedProject(): ManagedProject {
        val cleanCode = projectCodeDraft.trim().takeIf {
            it.isNotEmpty() && isProjectIdAvailable(it)
        } ?: project.projectCode.ifBlank { project.id }
        val cleanWorkType = workTypeDraft.trim().ifBlank { project.workType }
        val shortWorkType = if (cleanWorkType.isNotEmpty()) {
            ManagedProject.shortWorkTypeTag(cleanWorkType)
        } else {
            ""
        }
        return project.copy(
            projectCode = cleanCode,
            location = stretchDraft.trim(),
            workType = cleanWorkType,
            natureOfWork = natureDraft.trim().ifBlank { project.natureOfWork },
            cameraConfig = project.cameraConfig.copy(
                defaultRoadSide = defaultRoadSide,
                defaultLane = normalizeOptionalField(defaultLane),
                defaultWorkType = shortWorkType,
                defaultActivity = normalizeOptionalField(defaultActivity),
                defaultSubActivity = normalizeOptionalField(defaultSubActivity)
            )
        )
    }

    fun emitAutoSave(roadSideChanged: Boolean = false) {
        validationBanner = null
        val built = buildUpdatedProject()
        lastEmittedProject = built
        onAutoSave(built, roadSideChanged)
    }

    val fieldSurfaceColor = if (c.isDark) Color(0xFF131823) else Color(0xFFF1F5F9)
    val segmentedTrackColor = if (c.isDark) Color(0xFF111621) else Color(0xFFEEF2F7)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("unified_project_quick_settings_panel"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Compact 1-line Header: Project Name + Active Badge + Projects Shortcut
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("quick_settings_header"),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = project.name,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = c.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .testTag("quick_settings_project_name")
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (project.isActive) c.success.copy(alpha = 0.16f) else fieldSurfaceColor)
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                        .testTag("quick_settings_status_badge")
                ) {
                    Text(
                        text = if (project.isActive) "ACTIVE" else "INACTIVE",
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (project.isActive) c.success else c.textSecondary
                    )
                }
            }

            Row(
                modifier = Modifier
                    .height(30.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(fieldSurfaceColor)
                    .clickable {
                        onAutoSave(buildUpdatedProject(), false)
                        onOpenAllProjects()
                    }
                    .padding(horizontal = 8.dp)
                    .testTag("quick_settings_all_projects_button"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.FolderOpen,
                    contentDescription = "All Projects",
                    tint = c.accent,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = "Projects",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.textPrimary
                )
            }
        }

        // Essential Fields Body (Responsive 2-column side-by-side layout; stacks only when too narrow)
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
        ) {
            val useTwoColumns = maxWidth >= 260.dp

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Row 1: Project ID * (Required dropdown) + Work Type * (Required dropdown)
                AdaptiveTwoColumnRow(useTwoColumns = useTwoColumns) { colModifier ->
                    CompactSmartDropdownField(
                        label = "Project ID",
                        required = true,
                        value = projectCodeDraft,
                        placeholder = "Select ID",
                        options = projectIdOptions,
                        customMode = projectIdCustomMode,
                        onCustomModeChange = { projectIdCustomMode = it },
                        onValueChange = {
                            projectCodeDraft = it
                            emitAutoSave(false)
                        },
                        fieldBg = fieldSurfaceColor,
                        hasError = idValidationError != null,
                        fieldTag = "quick_settings_input_project_id",
                        customInputTag = "quick_settings_custom_project_id",
                        modifier = colModifier
                    )
                    CompactSmartDropdownField(
                        label = "Work Type",
                        required = true,
                        value = workTypeDraft,
                        placeholder = "Select type",
                        options = ManagedProject.WORK_TYPE_OPTIONS,
                        customMode = workTypeCustomMode,
                        onCustomModeChange = { workTypeCustomMode = it },
                        displayTransform = { raw ->
                            val short = ManagedProject.shortWorkTypeTag(raw)
                            ManagedProject.WORK_TYPE_OPTIONS.firstOrNull {
                                it.equals(raw, ignoreCase = true) ||
                                    ManagedProject.shortWorkTypeTag(it).equals(short, ignoreCase = true)
                            } ?: raw
                        },
                        onValueChange = {
                            workTypeDraft = it
                            emitAutoSave(false)
                        },
                        fieldBg = fieldSurfaceColor,
                        hasError = workTypeValidationError != null,
                        fieldTag = "quick_settings_input_work_type",
                        customInputTag = "quick_settings_custom_work_type",
                        modifier = colModifier
                    )
                }

                // Row 2: Stretch Name (Optional input) + Nature of Work * (Required dropdown)
                AdaptiveTwoColumnRow(useTwoColumns = useTwoColumns) { colModifier ->
                    CompactBorderlessInputField(
                        label = "Stretch Name",
                        value = stretchDraft,
                        placeholder = "Optional",
                        onValueChange = {
                            stretchDraft = it
                            emitAutoSave(false)
                        },
                        fieldBg = fieldSurfaceColor,
                        inputTag = "quick_settings_input_stretch_name",
                        modifier = colModifier
                    )
                    CompactSmartDropdownField(
                        label = "Nature of Work",
                        required = true,
                        value = natureDraft,
                        placeholder = "Select nature",
                        options = ManagedProject.NATURE_OF_WORK_OPTIONS,
                        customMode = natureCustomMode,
                        onCustomModeChange = { natureCustomMode = it },
                        displayTransform = { raw ->
                            val short = ManagedProject.shortNatureOfWorkTag(raw)
                            ManagedProject.NATURE_OF_WORK_OPTIONS.firstOrNull {
                                it.equals(raw, ignoreCase = true) ||
                                    ManagedProject.shortNatureOfWorkTag(it).equals(short, ignoreCase = true)
                            } ?: raw
                        },
                        onValueChange = {
                            natureDraft = it
                            emitAutoSave(false)
                        },
                        fieldBg = fieldSurfaceColor,
                        hasError = natureValidationError != null,
                        fieldTag = "quick_settings_input_nature_of_work",
                        customInputTag = "quick_settings_custom_nature_of_work",
                        modifier = colModifier
                    )
                }

                // Row 3: Road Side Compact Horizontal Segmented Selector ("RHS | LHS | BHS | MEDIAN | NONE")
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "Road Side",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = c.textSecondary,
                        modifier = Modifier.padding(start = 2.dp)
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(segmentedTrackColor)
                            .padding(3.dp)
                            .testTag("quick_settings_road_side_selector"),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        QUICK_SETTINGS_ROAD_SIDES.forEach { side ->
                            val selected = defaultRoadSide.equals(side, ignoreCase = true)
                            val segmentBg by animateColorAsState(
                                targetValue = if (selected) c.accent else Color.Transparent,
                                animationSpec = tween(160),
                                label = "road_side_bg_$side"
                            )
                            val segmentText by animateColorAsState(
                                targetValue = if (selected) c.onAccent else c.textSecondary,
                                animationSpec = tween(160),
                                label = "road_side_fg_$side"
                            )
                            Box(
                                modifier = Modifier
                                    .weight(if (side == "MEDIAN") 1.18f else 1f)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(segmentBg)
                                    .clickable(role = Role.RadioButton) {
                                        defaultRoadSide = side
                                        emitAutoSave(true)
                                    }
                                    .testTag("quick_settings_side_${side.lowercase()}"),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = side,
                                    fontSize = 10.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = segmentText,
                                    maxLines = 1,
                                    softWrap = false,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }
                }

                // Row 4: Lane (Optional dropdown) + Activity (Optional searchable dropdown)
                AdaptiveTwoColumnRow(useTwoColumns = useTwoColumns) { colModifier ->
                    CompactSmartDropdownField(
                        label = "Lane",
                        required = false,
                        value = defaultLane,
                        placeholder = "NONE",
                        options = laneOptions,
                        customMode = laneCustomMode,
                        onCustomModeChange = { laneCustomMode = it },
                        onValueChange = { selected ->
                            defaultLane = normalizeOptionalField(selected)
                            emitAutoSave(false)
                        },
                        fieldBg = fieldSurfaceColor,
                        hasError = false,
                        fieldTag = "quick_settings_input_lane",
                        customInputTag = "quick_settings_custom_lane",
                        modifier = colModifier
                    )
                    CompactSearchableTriggerField(
                        label = "Activity",
                        value = defaultActivity,
                        placeholder = "NONE",
                        customMode = activityCustomMode,
                        onOpenPicker = { showActivityPicker = true },
                        onCustomValueChange = {
                            defaultActivity = it
                            emitAutoSave(false)
                        },
                        onCloseCustomMode = { activityCustomMode = false },
                        fieldBg = fieldSurfaceColor,
                        fieldTag = "quick_settings_input_activity",
                        customInputTag = "quick_settings_custom_activity",
                        modifier = colModifier
                    )
                }

                // Row 5: Sub-Activity (Optional compact single-row input)
                CompactBorderlessInputField(
                    label = "Sub-Activity",
                    value = defaultSubActivity,
                    placeholder = "Optional",
                    onValueChange = {
                        defaultSubActivity = it
                        emitAutoSave(false)
                    },
                    fieldBg = fieldSurfaceColor,
                    inputTag = "quick_settings_input_sub_activity",
                    modifier = Modifier.fillMaxWidth()
                )

                val activeError = validationBanner ?: idValidationError ?: workTypeValidationError ?: natureValidationError
                if (activeError != null) {
                    Text(
                        text = activeError,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = c.error,
                        modifier = Modifier
                            .padding(start = 2.dp)
                            .testTag("quick_settings_validation_error")
                    )
                }
            }
        }

        // Compact Side-by-Side Bottom Actions: Use Defaults | Done
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(0.95f)
                    .height(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(fieldSurfaceColor)
                    .clickable(role = Role.Button) {
                        val currentWork = workTypeDraft.trim().ifBlank { project.workType }
                        val defaults = ProjectCameraConfig(
                            defaultWorkType = if (currentWork.isNotBlank()) {
                                ManagedProject.shortWorkTypeTag(currentWork)
                            } else {
                                ""
                            }
                        )
                        defaultRoadSide = defaults.defaultRoadSide
                        defaultLane = defaults.defaultLane
                        defaultActivity = defaults.defaultActivity
                        defaultSubActivity = defaults.defaultSubActivity
                        laneCustomMode = false
                        activityCustomMode = false
                        validationBanner = null
                        val resetProject = buildUpdatedProject().copy(cameraConfig = defaults)
                        lastEmittedProject = resetProject
                        onUseDefaults(resetProject)
                    }
                    .testTag("quick_settings_use_defaults_button"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Use Defaults",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.textPrimary,
                    maxLines = 1
                )
            }

            Button(
                onClick = {
                    val err = idValidationError ?: workTypeValidationError ?: natureValidationError
                    if (err != null) {
                        validationBanner = err
                    } else {
                        val finalProject = buildUpdatedProject()
                        lastEmittedProject = finalProject
                        onDone(finalProject)
                    }
                },
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = c.accent,
                    contentColor = c.onAccent
                ),
                elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier
                    .weight(1.05f)
                    .height(38.dp)
                    .testTag("quick_settings_done_button")
            ) {
                Text(
                    text = "Done",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }
        }
    }

    // Searchable Activity Picker (long list of 27 existing highway activities + Custom / Manual Input)
    if (showActivityPicker) {
        CompactSearchableListDialog(
            title = "Select Activity",
            options = ProjectProfile.ACTIVITY_PRESETS + ManagedProject.CUSTOM_OPTION_LABEL,
            selectedValue = defaultActivity.ifBlank { "None" },
            onSelect = { chosen ->
                showActivityPicker = false
                if (chosen == ManagedProject.CUSTOM_OPTION_LABEL) {
                    activityCustomMode = true
                } else {
                    activityCustomMode = false
                    defaultActivity = normalizeOptionalField(chosen)
                    emitAutoSave(false)
                }
            },
            onDismiss = { showActivityPicker = false }
        )
    }
}

@Composable
private fun AdaptiveTwoColumnRow(
    useTwoColumns: Boolean,
    content: @Composable (Modifier) -> Unit
) {
    if (useTwoColumns) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Top
        ) {
            content(Modifier.weight(1f))
        }
    } else {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            content(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun CompactBorderlessInputField(
    label: String,
    value: String,
    placeholder: String,
    onValueChange: (String) -> Unit,
    fieldBg: Color,
    inputTag: String,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(
            text = label,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            color = c.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 2.dp)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(38.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(fieldBg)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        fontSize = 12.sp,
                        color = c.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = TextStyle(
                        color = c.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    cursorBrush = SolidColor(c.accent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(inputTag)
                )
            }
            if (value.isNotEmpty()) {
                Icon(
                    imageVector = Icons.Default.Clear,
                    contentDescription = "Clear $label",
                    tint = c.textMuted,
                    modifier = Modifier
                        .size(15.dp)
                        .clickable { onValueChange("") }
                )
            }
        }
    }
}

@Composable
private fun CompactSmartDropdownField(
    label: String,
    required: Boolean,
    value: String,
    placeholder: String,
    options: List<String>,
    customMode: Boolean,
    onCustomModeChange: (Boolean) -> Unit,
    onValueChange: (String) -> Unit,
    fieldBg: Color,
    hasError: Boolean,
    fieldTag: String,
    customInputTag: String,
    displayTransform: (String) -> String = { it },
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    var expanded by remember { mutableStateOf(false) }
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(160, easing = FastOutSlowInEasing),
        label = "dropdown_arrow_$label"
    )
    val displayText = if (value.isBlank()) "" else displayTransform(value)

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.padding(start = 2.dp)
        ) {
            Text(
                text = label,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
                color = if (hasError) c.error else c.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (required) {
                Text(
                    text = "*",
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (hasError) c.error else c.accent
                )
            }
        }

        if (customMode) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(fieldBg)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (value.isEmpty()) {
                        Text(
                            text = "Enter $label",
                            fontSize = 12.sp,
                            color = c.textMuted,
                            maxLines = 1
                        )
                    }
                    BasicTextField(
                        value = value,
                        onValueChange = onValueChange,
                        singleLine = true,
                        textStyle = TextStyle(
                            color = c.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        cursorBrush = SolidColor(c.accent),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag(customInputTag)
                    )
                }
                Icon(
                    imageVector = Icons.Default.KeyboardArrowDown,
                    contentDescription = "Choose preset for $label",
                    tint = c.accent,
                    modifier = Modifier
                        .size(16.dp)
                        .clickable {
                            onCustomModeChange(false)
                            expanded = true
                        }
                )
            }
        } else {
            Box(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(38.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (hasError) c.error.copy(alpha = 0.10f) else fieldBg)
                        .clickable(role = Role.DropdownList) { expanded = true }
                        .padding(horizontal = 10.dp)
                        .testTag(fieldTag),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = displayText.ifBlank { placeholder },
                        fontSize = 12.sp,
                        fontWeight = if (displayText.isNotBlank()) FontWeight.Medium else FontWeight.Normal,
                        color = if (displayText.isNotBlank()) c.textPrimary else c.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 4.dp)
                    )
                    Icon(
                        imageVector = Icons.Default.KeyboardArrowDown,
                        contentDescription = "Select $label",
                        tint = if (expanded) c.accent else c.textMuted,
                        modifier = Modifier
                            .size(15.dp)
                            .rotate(arrowRotation)
                    )
                }

                DropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false },
                    modifier = Modifier
                        .background(if (c.isDark) Color(0xFF121722) else c.surface)
                        .widthIn(min = 160.dp, max = 260.dp)
                ) {
                    options.forEach { option ->
                        val isCustomOption = option == ManagedProject.CUSTOM_OPTION_LABEL
                        val isSelected = !isCustomOption && (
                            displayText.equals(option, ignoreCase = true) ||
                                value.equals(option, ignoreCase = true) ||
                                (value.isBlank() && option.equals("None", ignoreCase = true))
                            )
                        DropdownMenuItem(
                            text = {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = if (isCustomOption) "Custom…" else option,
                                        fontSize = 12.sp,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = when {
                                            isCustomOption -> c.accent
                                            isSelected -> c.accent
                                            else -> c.textPrimary
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (isSelected) {
                                        Icon(
                                            imageVector = Icons.Default.Check,
                                            contentDescription = null,
                                            tint = c.accent,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                            },
                            onClick = {
                                expanded = false
                                if (isCustomOption) {
                                    onCustomModeChange(true)
                                } else {
                                    onCustomModeChange(false)
                                    onValueChange(option)
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactSearchableTriggerField(
    label: String,
    value: String,
    placeholder: String,
    customMode: Boolean,
    onOpenPicker: () -> Unit,
    onCustomValueChange: (String) -> Unit,
    onCloseCustomMode: () -> Unit,
    fieldBg: Color,
    fieldTag: String,
    customInputTag: String,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Text(
            text = label,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.Medium,
            color = c.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 2.dp)
        )
        if (customMode) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(fieldBg)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (value.isEmpty()) {
                        Text(
                            text = "Enter $label",
                            fontSize = 12.sp,
                            color = c.textMuted,
                            maxLines = 1
                        )
                    }
                    BasicTextField(
                        value = value,
                        onValueChange = onCustomValueChange,
                        singleLine = true,
                        textStyle = TextStyle(
                            color = c.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        cursorBrush = SolidColor(c.accent),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag(customInputTag)
                    )
                }
                Icon(
                    imageVector = Icons.Default.KeyboardArrowDown,
                    contentDescription = "Choose preset for $label",
                    tint = c.accent,
                    modifier = Modifier
                        .size(16.dp)
                        .clickable {
                            onCloseCustomMode()
                            onOpenPicker()
                        }
                )
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(fieldBg)
                    .clickable(role = Role.DropdownList, onClick = onOpenPicker)
                    .padding(horizontal = 10.dp)
                    .testTag(fieldTag),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = value.ifBlank { placeholder },
                    fontSize = 12.sp,
                    fontWeight = if (value.isNotBlank()) FontWeight.Medium else FontWeight.Normal,
                    color = if (value.isNotBlank()) c.textPrimary else c.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 4.dp)
                )
                Icon(
                    imageVector = Icons.Default.KeyboardArrowDown,
                    contentDescription = "Select $label",
                    tint = c.textMuted,
                    modifier = Modifier.size(15.dp)
                )
            }
        }
    }
}

@Composable
private fun CompactSearchableListDialog(
    title: String,
    options: List<String>,
    selectedValue: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val c = CtecsTheme.colors
    var query by remember { mutableStateOf("") }
    val filtered = remember(query, options) {
        val q = query.trim()
        if (q.isEmpty()) {
            options
        } else {
            options.filter {
                it == ManagedProject.CUSTOM_OPTION_LABEL || it.contains(q, ignoreCase = true)
            }
        }
    }
    val sheetBg = if (c.isDark) Color(0xFF0C1018) else c.surface
    val searchBg = if (c.isDark) Color(0xFF151B28) else Color(0xFFF1F5F9)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = sheetBg,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            modifier = Modifier
                .fillMaxWidth(0.86f)
                .widthIn(max = 360.dp)
                .heightIn(max = 420.dp)
                .testTag("quick_settings_activity_picker")
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = title,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = c.textPrimary
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(36.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(searchBg)
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        tint = c.accent,
                        modifier = Modifier.size(15.dp)
                    )
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (query.isEmpty()) {
                            Text("Search activity…", fontSize = 12.sp, color = c.textMuted)
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            textStyle = TextStyle(color = c.textPrimary, fontSize = 12.sp),
                            cursorBrush = SolidColor(c.accent),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("quick_settings_activity_search")
                        )
                    }
                    if (query.isNotEmpty()) {
                        IconButton(
                            onClick = { query = "" },
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Clear,
                                contentDescription = "Clear search",
                                tint = c.textMuted,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }
                }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    items(filtered, key = { it }) { option ->
                        val isCustom = option == ManagedProject.CUSTOM_OPTION_LABEL
                        val isSelected = !isCustom && selectedValue.equals(option, ignoreCase = true)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(36.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (isSelected) c.accent.copy(alpha = 0.14f) else Color.Transparent
                                )
                                .clickable { onSelect(option) }
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = if (isCustom) "Custom / Manual Input…" else option,
                                fontSize = 12.5.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                color = when {
                                    isCustom -> c.accent
                                    isSelected -> c.accent
                                    else -> c.textPrimary
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (isSelected) {
                                Icon(
                                    imageVector = Icons.Default.Check,
                                    contentDescription = null,
                                    tint = c.accent,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                    }
                }
            }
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
