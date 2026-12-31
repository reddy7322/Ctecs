package com.example.ui.tools

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import com.example.ui.theme.pencilDraftingSheetBackground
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.SmartActivityEntity
import com.example.model.ProjectProfile
import com.example.ui.MainViewModel
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.ctecsBorderlessInputColors

private sealed class ShareActivitySelection {
    abstract val selectionKey: String
    data object ActiveProjectLive : ShareActivitySelection() {
        override val selectionKey: String = "live_active"
    }
    data class PresetActivity(val name: String) : ShareActivitySelection() {
        override val selectionKey: String = "preset:$name"
    }
    data class StoredRecord(val record: SmartActivityEntity) : ShareActivitySelection() {
        override val selectionKey: String = "record:${record.id}"
    }
}

/**
 * Dedicated Smart Activity Share preview & dispatch screen inside Tools -> Highway Tools.
 * Strictly reads real active project, saved activity records, live chainage, and GPS data
 * without modifying saved records or fabricating values.
 */
@Composable
fun SmartActivityShareScreen(
    viewModel: MainViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val c = CtecsTheme.colors

    val activeProject by viewModel.activeManagedProject.collectAsStateWithLifecycle()
    val projectProfile by viewModel.projectProfile.collectAsStateWithLifecycle()
    val liveMatchResult by viewModel.liveMatchResult.collectAsStateWithLifecycle()
    val locationState by viewModel.locationState.collectAsStateWithLifecycle()
    val currentLocationName by viewModel.currentLocationName.collectAsStateWithLifecycle()

    val projectId = activeProject?.id ?: projectProfile.projectId
    val storedActivities by remember(projectId) {
        if (projectId.isNotBlank()) {
            viewModel.smartHighwayRepository.getActivitiesForProject(projectId)
        } else {
            kotlinx.coroutines.flow.flowOf(emptyList())
        }
    }.collectAsStateWithLifecycle(initialValue = emptyList())

    var selectedKey by rememberSaveable(projectId) { mutableStateOf("live_active") }
    var includeGps by rememberSaveable { mutableStateOf(true) }
    var detailsExpanded by rememberSaveable { mutableStateOf(false) }
    var showActivityMenu by remember { mutableStateOf(false) }

    val availableSelections = remember(storedActivities, projectProfile.activity) {
        buildList<ShareActivitySelection> {
            add(ShareActivitySelection.ActiveProjectLive)
            storedActivities.forEach { add(ShareActivitySelection.StoredRecord(it)) }
            val commonPresets = listOf(
                "BC Laying",
                "DBM Laying",
                "Milling",
                "Tack Coat",
                "Glass Grid",
                "Road Marking",
                "Drainage Work",
                "Shoulder Work",
                "Maintenance Work"
            )
            val existingNames = ProjectProfile.ACTIVITY_PRESETS
                .filterNot { it.equals("None", ignoreCase = true) }
            (commonPresets + existingNames)
                .distinctBy { it.lowercase() }
                .forEach { name ->
                    add(ShareActivitySelection.PresetActivity(name))
                }
        }
    }

    val currentSelection = remember(availableSelections, selectedKey) {
        availableSelections.firstOrNull { it.selectionKey == selectedKey }
            ?: ShareActivitySelection.ActiveProjectLive
    }

    val preview = remember(
        activeProject,
        projectProfile,
        currentSelection,
        liveMatchResult,
        locationState,
        currentLocationName,
        includeGps
    ) {
        val input = SmartActivityShareInput(
            managedProject = activeProject,
            projectProfile = projectProfile,
            activityRecord = (currentSelection as? ShareActivitySelection.StoredRecord)?.record,
            activityOverride = (currentSelection as? ShareActivitySelection.PresetActivity)?.name,
            liveMatchResult = liveMatchResult,
            locationState = locationState,
            locationName = currentLocationName,
            includeGps = includeGps
        )
        SmartActivityShareGenerator.generate(input)
    }

    var editableMessage by rememberSaveable(projectId, currentSelection.selectionKey) {
        mutableStateOf(preview.message)
    }
    var hasUserEdited by rememberSaveable(projectId, currentSelection.selectionKey) {
        mutableStateOf(false)
    }
    var feedbackNotice by remember { mutableStateOf<String?>(null) }

    // Refresh preview automatically when live/selected data updates, UNLESS user edited the message
    LaunchedEffect(preview.message, hasUserEdited) {
        if (!hasUserEdited) {
            editableMessage = preview.message
        }
    }

    val handleRegenerate: () -> Unit = {
        hasUserEdited = false
        editableMessage = preview.message
        feedbackNotice = "Message regenerated from current data"
    }

    val handleCopy: () -> Unit = {
        val ok = SmartActivityShareHelper.copyToClipboard(context, editableMessage)
        val msg = if (ok) "Copied to clipboard" else "Unable to copy message"
        feedbackNotice = msg
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }

    val handleNativeShare: () -> Unit = {
        val result = SmartActivityShareHelper.shareViaNativeSheet(
            context = context,
            text = editableMessage,
            subject = preview.shareSubject
        )
        val msg = if (result == ShareDispatchResult.OPENED_NATIVE_CHOOSER) {
            "Opening share sheet…"
        } else {
            "No compatible sharing app available"
        }
        feedbackNotice = msg
        if (result == ShareDispatchResult.FAILED_NO_APP) {
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    val handleWhatsAppShare: () -> Unit = {
        val result = SmartActivityShareHelper.shareViaWhatsAppOrFallback(
            context = context,
            text = editableMessage,
            subject = preview.shareSubject
        )
        val msg = when (result) {
            ShareDispatchResult.OPENED_WHATSAPP -> "Opening WhatsApp…"
            ShareDispatchResult.OPENED_WHATSAPP_BUSINESS -> "Opening WhatsApp Business…"
            ShareDispatchResult.OPENED_NATIVE_CHOOSER_FALLBACK -> "WhatsApp unavailable — opened share sheet"
            else -> "No compatible sharing app available"
        }
        feedbackNotice = msg
        if (result == ShareDispatchResult.OPENED_NATIVE_CHOOSER_FALLBACK ||
            result == ShareDispatchResult.FAILED_NO_APP
        ) {
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    val summaryAndDetailsBlock: @Composable (Modifier) -> Unit = { blockModifier ->
        Column(
            modifier = blockModifier,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Compact Summary Card: Project, Activity, Chainage
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = c.surface,
                border = BorderStroke(1.dp, c.subtleSeparator.copy(alpha = 0.7f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("smart_share_summary_card")
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = preview.projectDisplay,
                        color = c.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("smart_share_project_text")
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(c.accent.copy(alpha = 0.14f))
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = preview.activityDisplay,
                                color = c.accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("smart_share_activity_badge")
                            )
                        }
                        Text(
                            text = "Ch: ${preview.chainageDisplay}",
                            color = c.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("smart_share_chainage_text")
                        )
                    }
                }
            }

            // Activity Selector (Saved records + Quick presets + Full dropdown)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Select Activity",
                        color = c.textSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Box {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { showActivityMenu = true }
                                .padding(horizontal = 8.dp, vertical = 6.dp)
                                .testTag("smart_share_all_activities_button"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "All (${availableSelections.size})",
                                color = c.accent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Icon(
                                imageVector = Icons.Default.KeyboardArrowDown,
                                contentDescription = "Choose activity",
                                tint = c.accent,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = showActivityMenu,
                            onDismissRequest = { showActivityMenu = false }
                        ) {
                            availableSelections.forEach { sel ->
                                val label = when (sel) {
                                    is ShareActivitySelection.ActiveProjectLive -> "Active Project (Live)"
                                    is ShareActivitySelection.StoredRecord -> {
                                        val ch = sel.record.fromChainage.ifBlank { sel.record.dateString }
                                        "${sel.record.activityLayer.ifBlank { "Activity" }} · $ch (Saved)"
                                    }
                                    is ShareActivitySelection.PresetActivity -> sel.name
                                }
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = label,
                                            fontWeight = if (sel.selectionKey == selectedKey) FontWeight.Bold else FontWeight.Normal,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    onClick = {
                                        selectedKey = sel.selectionKey
                                        hasUserEdited = false
                                        feedbackNotice = null
                                        showActivityMenu = false
                                    }
                                )
                            }
                        }
                    }
                }

                val quickChips = remember(availableSelections) {
                    val saved = availableSelections.filterIsInstance<ShareActivitySelection.StoredRecord>().take(3)
                    val presets = availableSelections.filterIsInstance<ShareActivitySelection.PresetActivity>().take(6)
                    listOf(ShareActivitySelection.ActiveProjectLive) + saved + presets
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    quickChips.forEach { sel ->
                        val chipLabel = when (sel) {
                            is ShareActivitySelection.ActiveProjectLive -> "Active"
                            is ShareActivitySelection.StoredRecord -> sel.record.activityLayer.ifBlank { "Saved" }
                            is ShareActivitySelection.PresetActivity -> sel.name
                        }
                        val isSelected = sel.selectionKey == selectedKey
                        FilterChip(
                            selected = isSelected,
                            onClick = {
                                selectedKey = sel.selectionKey
                                hasUserEdited = false
                                feedbackNotice = null
                            },
                            label = {
                                Text(
                                    text = chipLabel,
                                    fontSize = 12.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = c.accent.copy(alpha = 0.16f),
                                selectedLabelColor = c.accent,
                                containerColor = c.surface,
                                labelColor = c.textSecondary
                            ),
                            modifier = Modifier.testTag("smart_share_chip_${sel.selectionKey.replace(" ", "_").lowercase()}")
                        )
                    }
                }
            }

            // Compact Expandable Relevant Details + GPS Privacy Toggle
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = c.surface,
                border = BorderStroke(1.dp, c.subtleSeparator.copy(alpha = 0.6f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { detailsExpanded = !detailsExpanded }
                            .padding(horizontal = 14.dp, vertical = 12.dp)
                            .testTag("smart_share_details_toggle"),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Included Details (${preview.fields.size})",
                            color = c.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Icon(
                            imageVector = if (detailsExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                            contentDescription = if (detailsExpanded) "Collapse details" else "Expand details",
                            tint = c.textSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    AnimatedVisibility(visible = detailsExpanded) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            HorizontalDivider(color = c.subtleSeparator.copy(alpha = 0.5f))
                            preview.fields.forEach { field ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = field.label,
                                        color = c.textSecondary,
                                        fontSize = 12.sp,
                                        modifier = Modifier.padding(end = 12.dp)
                                    )
                                    Text(
                                        text = field.value,
                                        color = c.textPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            HorizontalDivider(color = c.subtleSeparator.copy(alpha = 0.5f))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Include GPS coordinates",
                                    color = c.textPrimary,
                                    fontSize = 12.5.sp
                                )
                                Switch(
                                    checked = includeGps,
                                    onCheckedChange = { includeGps = it },
                                    colors = SwitchDefaults.colors(checkedTrackColor = c.accent),
                                    modifier = Modifier.testTag("smart_share_gps_toggle")
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val previewAndEditorBlock: @Composable (Modifier) -> Unit = { blockModifier ->
        Column(
            modifier = blockModifier,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Message Preview",
                        color = c.textPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (hasUserEdited) {
                        Text(
                            text = "Edited",
                            color = c.accent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                IconButton(
                    onClick = handleRegenerate,
                    modifier = Modifier.testTag("smart_share_regenerate_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Regenerate message",
                        tint = c.accent,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            OutlinedTextField(
                value = editableMessage,
                onValueChange = {
                    editableMessage = it
                    hasUserEdited = true
                    feedbackNotice = null
                },
                shape = RoundedCornerShape(14.dp),
                colors = ctecsBorderlessInputColors(
                    containerColor = c.surface,
                    accentColor = c.accent
                ),
                minLines = 8,
                maxLines = 18,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 190.dp)
                    .testTag("smart_share_message_editor")
            )

            feedbackNotice?.let { notice ->
                Text(
                    text = notice,
                    color = c.textSecondary,
                    fontSize = 11.5.sp,
                    modifier = Modifier.testTag("smart_share_feedback_text")
                )
            }
        }
    }

    val actionsBar: @Composable () -> Unit = {
        Surface(
            color = c.background,
            tonalElevation = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val isPencil = c.isPencilArt
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (isPencil) {
                        com.example.ui.theme.PencilOutlinedButton(
                            text = "Copy",
                            icon = com.example.ui.theme.PencilArtActionIcons.Copy,
                            onClick = handleCopy,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("smart_share_copy_button")
                        )
                        com.example.ui.theme.PencilPrimaryButton(
                            text = "Share",
                            icon = com.example.ui.theme.PencilArtActionIcons.Share,
                            onClick = handleNativeShare,
                            modifier = Modifier
                                .weight(1.1f)
                                .testTag("smart_share_native_button")
                        )
                    } else {
                        OutlinedButton(
                            onClick = handleCopy,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, c.subtleSeparator),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("smart_share_copy_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = null,
                                tint = c.textPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Copy", color = c.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }

                        Button(
                            onClick = handleNativeShare,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier
                                .weight(1.1f)
                                .height(48.dp)
                                .testTag("smart_share_native_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Share,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Share", fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (isPencil) {
                        com.example.ui.theme.PencilPrimaryButton(
                            text = "WhatsApp",
                            icon = Icons.Default.Chat,
                            accentColor = c.success,
                            onClick = handleWhatsAppShare,
                            modifier = Modifier
                                .weight(1.15f)
                                .testTag("smart_share_whatsapp_button")
                        )
                        com.example.ui.theme.PencilOutlinedButton(
                            text = "More Apps",
                            icon = com.example.ui.theme.PencilArtActionIcons.MoreVert,
                            onClick = handleNativeShare,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("smart_share_more_apps_button")
                        )
                    } else {
                        Button(
                            onClick = handleWhatsAppShare,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF16A34A),
                                contentColor = Color.White
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier
                                .weight(1.15f)
                                .height(48.dp)
                                .testTag("smart_share_whatsapp_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Chat,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("WhatsApp", fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }

                        OutlinedButton(
                            onClick = handleNativeShare,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, c.subtleSeparator),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("smart_share_more_apps_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.MoreHoriz,
                                contentDescription = null,
                                tint = c.textPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("More Apps", color = c.textPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                    }
                }
            }
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .then(
                if (c.isPencilArt) {
                    Modifier.pencilDraftingSheetBackground(enabled = true, isDarkGraphite = c.isDark)
                } else {
                    Modifier.background(c.background)
                }
            )
            .testTag("smart_activity_share_screen")
    ) {
        val isWideLayout = maxWidth >= 680.dp
        if (isWideLayout) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Column(
                    modifier = Modifier
                        .weight(0.45f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
                ) {
                    summaryAndDetailsBlock(Modifier.fillMaxWidth())
                }
                Column(
                    modifier = Modifier
                        .weight(0.55f)
                        .fillMaxHeight()
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                    ) {
                        previewAndEditorBlock(Modifier.fillMaxWidth())
                    }
                    actionsBar()
                }
            }
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    summaryAndDetailsBlock(Modifier.fillMaxWidth())
                    previewAndEditorBlock(Modifier.fillMaxWidth())
                    Spacer(Modifier.height(4.dp))
                }
                HorizontalDivider(color = c.subtleSeparator.copy(alpha = 0.5f))
                actionsBar()
            }
        }
    }
}
