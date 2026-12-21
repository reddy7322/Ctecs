package com.example.ui.dialogs

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.ManagedProject
import com.example.parser.ExternalImportFileStatus
import com.example.parser.ExternalImportStep
import com.example.parser.ExternalImportUiState
import com.example.parser.ExternalStagedImportFile
import com.example.ui.theme.CtecsTheme

/**
 * Ultra-minimalist confirmation dialog for KMZ/KML files opened or shared from external apps.
 */
@Composable
fun ExternalKmzImportDialog(
    state: ExternalImportUiState,
    existingProjects: List<ManagedProject>,
    onCreateNewProjectClick: () -> Unit,
    onAddToExistingClick: () -> Unit,
    onConfirmCreateProject: (String) -> Unit,
    onSelectExistingProject: (String) -> Unit,
    onBack: () -> Unit,
    onDismiss: () -> Unit
) {
    val c = CtecsTheme.colors
    var projectNameInput by remember(state.suggestedProjectName) {
        mutableStateOf(state.suggestedProjectName)
    }
    var nameValidationError by remember(state.step) { mutableStateOf<String?>(null) }

    LaunchedEffect(state.step, state.suggestedProjectName) {
        if (state.step == ExternalImportStep.CREATE_PROJECT && projectNameInput.isBlank()) {
            projectNameInput = state.suggestedProjectName
        }
    }

    val handleDismissRequest: () -> Unit = when (state.step) {
        ExternalImportStep.IMPORTING -> ({})
        ExternalImportStep.CREATE_PROJECT,
        ExternalImportStep.SELECT_PROJECT -> onBack
        ExternalImportStep.CHOICE -> onDismiss
    }

    val validCount = remember(state.files) { state.importableFiles.size }
    val selectableProjects = remember(existingProjects) {
        existingProjects.filter { !it.isArchived }
            .ifEmpty { existingProjects }
    }

    AlertDialog(
        onDismissRequest = handleDismissRequest,
        containerColor = c.surface,
        titleContentColor = c.textPrimary,
        textContentColor = c.textSecondary,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.testTag("external_kmz_import_dialog"),
        title = {
            val title = when (state.step) {
                ExternalImportStep.CHOICE -> if (state.files.size > 1) "Import Files" else "Import File"
                ExternalImportStep.CREATE_PROJECT -> "Create New Project"
                ExternalImportStep.SELECT_PROJECT -> "Select Project"
                ExternalImportStep.IMPORTING -> "Importing"
            }
            Text(
                text = title,
                color = c.textPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            when (state.step) {
                ExternalImportStep.CHOICE -> {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (state.files.size == 1) {
                            SingleFileSummaryRow(state.files.first())
                        } else {
                            LazyColumn(
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 180.dp)
                                    .testTag("external_import_file_list")
                            ) {
                                items(state.files, key = { it.id }) { file ->
                                    CompactFileListRow(file)
                                }
                            }
                        }

                        if (!state.errorMessage.isNullOrBlank()) {
                            Text(
                                text = state.errorMessage,
                                color = c.error,
                                fontSize = 12.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Spacer(modifier = Modifier.height(2.dp))

                        Button(
                            onClick = onCreateNewProjectClick,
                            enabled = validCount > 0,
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = c.accent,
                                contentColor = c.onAccent
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("external_import_create_project_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CreateNewFolder,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Create New Project",
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        OutlinedButton(
                            onClick = onAddToExistingClick,
                            enabled = validCount > 0 && selectableProjects.isNotEmpty(),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(
                                1.dp,
                                if (validCount > 0 && selectableProjects.isNotEmpty()) {
                                    c.accent.copy(alpha = 0.5f)
                                } else {
                                    c.textMuted.copy(alpha = 0.25f)
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("external_import_add_existing_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AddCircleOutline,
                                contentDescription = null,
                                tint = if (validCount > 0 && selectableProjects.isNotEmpty()) c.accent else c.textMuted,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Add to Existing Project",
                                color = if (validCount > 0 && selectableProjects.isNotEmpty()) c.textPrimary else c.textMuted,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                ExternalImportStep.CREATE_PROJECT -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = projectNameInput,
                            onValueChange = {
                                projectNameInput = it
                                if (nameValidationError != null) nameValidationError = null
                            },
                            label = { Text("Project name", fontSize = 12.sp) },
                            singleLine = true,
                            isError = nameValidationError != null,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                            keyboardActions = KeyboardActions(
                                onDone = {
                                    val trimmed = projectNameInput.trim()
                                    if (trimmed.isEmpty()) {
                                        nameValidationError = "Enter a project name"
                                    } else {
                                        onConfirmCreateProject(trimmed)
                                    }
                                }
                            ),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = c.accent,
                                unfocusedBorderColor = c.textMuted.copy(alpha = 0.35f),
                                focusedLabelColor = c.accent,
                                unfocusedLabelColor = c.textSecondary,
                                focusedTextColor = c.textPrimary,
                                unfocusedTextColor = c.textPrimary,
                                cursorColor = c.accent
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("external_import_project_name_input")
                        )
                        if (nameValidationError != null) {
                            Text(
                                text = nameValidationError.orEmpty(),
                                color = c.error,
                                fontSize = 11.5.sp
                            )
                        }
                    }
                }

                ExternalImportStep.SELECT_PROJECT -> {
                    if (selectableProjects.isEmpty()) {
                        Text(
                            text = "No projects available",
                            color = c.textSecondary,
                            fontSize = 13.sp
                        )
                    } else {
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 220.dp)
                                .testTag("external_import_project_list")
                        ) {
                            items(selectableProjects, key = { it.id }) { project ->
                                val fileCount = project.associatedRouteIds.size
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = c.secondarySurface,
                                    border = if (project.isActive) {
                                        BorderStroke(1.dp, c.accent.copy(alpha = 0.5f))
                                    } else {
                                        null
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { onSelectExistingProject(project.id) }
                                        .testTag("external_import_project_item_${project.id}")
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.FolderOpen,
                                            contentDescription = null,
                                            tint = if (project.isActive) c.accent else c.textSecondary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = project.name,
                                            color = c.textPrimary,
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            text = when (fileCount) {
                                                0 -> "Empty"
                                                1 -> "1 file"
                                                else -> "$fileCount files"
                                            },
                                            color = c.textMuted,
                                            fontSize = 11.sp
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                ExternalImportStep.IMPORTING -> {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = state.progressText ?: "Importing...",
                            color = c.textSecondary,
                            fontSize = 12.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        LinearProgressIndicator(
                            progress = {
                                if (state.totalToImport > 0) {
                                    (state.currentFileIndex.toFloat() / state.totalToImport.toFloat())
                                        .coerceIn(0.1f, 1f)
                                } else {
                                    0.25f
                                }
                            },
                            color = c.accent,
                            trackColor = c.secondarySurface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp))
                        )
                    }
                }
            }
        },
        confirmButton = {
            if (state.step == ExternalImportStep.CREATE_PROJECT) {
                Button(
                    onClick = {
                        val trimmed = projectNameInput.trim()
                        if (trimmed.isEmpty()) {
                            nameValidationError = "Enter a project name"
                        } else {
                            onConfirmCreateProject(trimmed)
                        }
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = c.accent,
                        contentColor = c.onAccent
                    ),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("external_import_confirm_create_button")
                ) {
                    Text(
                        text = "Import",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        },
        dismissButton = {
            when (state.step) {
                ExternalImportStep.CHOICE -> {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("external_import_cancel_button")
                    ) {
                        Text(
                            text = "Cancel",
                            color = c.textSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
                ExternalImportStep.CREATE_PROJECT,
                ExternalImportStep.SELECT_PROJECT -> {
                    TextButton(
                        onClick = onBack,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("external_import_back_button")
                    ) {
                        Text(
                            text = "Back",
                            color = c.textSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
                ExternalImportStep.IMPORTING -> Unit
            }
        }
    )
}

@Composable
private fun SingleFileSummaryRow(file: ExternalStagedImportFile) {
    val c = CtecsTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = "\"${file.displayName}\"",
            color = c.textPrimary,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag("external_import_single_filename")
        )
        if (!file.isImportable && !file.statusMessage.isNullOrBlank()) {
            Text(
                text = file.statusMessage,
                color = if (file.status == ExternalImportFileStatus.DUPLICATE_IN_BATCH) c.warning else c.error,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun CompactFileListRow(file: ExternalStagedImportFile) {
    val c = CtecsTheme.colors
    val statusColor = when (file.status) {
        ExternalImportFileStatus.VALID -> c.success
        ExternalImportFileStatus.DUPLICATE_IN_BATCH -> c.warning
        else -> c.error
    }
    val statusIcon = when (file.status) {
        ExternalImportFileStatus.VALID -> Icons.Rounded.CheckCircle
        else -> Icons.Rounded.ErrorOutline
    }
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = c.secondarySurface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Description,
                contentDescription = null,
                tint = c.textSecondary,
                modifier = Modifier.size(16.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = file.displayName,
                    color = c.textPrimary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!file.isImportable && !file.statusMessage.isNullOrBlank()) {
                    Text(
                        text = file.statusMessage,
                        color = statusColor,
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Icon(
                imageVector = statusIcon,
                contentDescription = file.statusMessage ?: "Valid",
                tint = statusColor,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}
