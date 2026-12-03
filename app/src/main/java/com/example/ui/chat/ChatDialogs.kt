package com.example.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Forward
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.example.chat.ChatAttachment
import com.example.chat.ChatMessage
import com.example.chat.ChatNameValidator
import com.example.chat.ChatPrivateConversation
import com.example.chat.ChatReportItem

@Composable
internal fun ChatMessageActionDialog(
    message: ChatMessage,
    isOwnMessage: Boolean,
    isAdminMode: Boolean,
    canPinMessage: Boolean,
    palette: ChatPalette,
    onDismiss: () -> Unit,
    onReply: () -> Unit,
    onForward: () -> Unit,
    onCopy: () -> Unit,
    onTogglePin: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onReport: () -> Unit
) {
    val canEdit = !message.isDeleted && !message.isPendingOffline && (isAdminMode || isOwnMessage)
    val canDelete = !message.isPendingOffline && (isAdminMode || isOwnMessage)
    val canReport = !isAdminMode && !isOwnMessage && !message.isDeleted && !message.isAdmin

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = palette.surface,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("chat_message_action_dialog")
        ) {
            Column(
                modifier = Modifier.padding(vertical = 8.dp, horizontal = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                if (!message.isDeleted) {
                    ActionSheetRow(
                        icon = Icons.AutoMirrored.Rounded.Reply,
                        label = "Reply",
                        tint = palette.textPrimary,
                        tag = "chat_action_reply",
                        onClick = onReply
                    )
                    ActionSheetRow(
                        icon = Icons.AutoMirrored.Rounded.Forward,
                        label = "Forward",
                        tint = palette.textPrimary,
                        tag = "chat_action_forward",
                        onClick = onForward
                    )
                    ActionSheetRow(
                        icon = Icons.Rounded.ContentCopy,
                        label = "Copy",
                        tint = palette.textPrimary,
                        tag = "chat_action_copy",
                        onClick = onCopy
                    )
                }
                if (canPinMessage && !message.isDeleted && !message.isPendingOffline) {
                    ActionSheetRow(
                        icon = Icons.Rounded.PushPin,
                        label = if (message.isPinned) "Unpin" else "Pin",
                        tint = palette.warning,
                        tag = "chat_action_pin",
                        onClick = onTogglePin
                    )
                }
                if (canEdit) {
                    ActionSheetRow(
                        icon = Icons.Rounded.Edit,
                        label = "Edit",
                        tint = palette.accent,
                        tag = "chat_action_edit",
                        onClick = onEdit
                    )
                }
                if (canDelete) {
                    ActionSheetRow(
                        icon = Icons.Rounded.DeleteOutline,
                        label = "Delete",
                        tint = palette.error,
                        tag = "chat_action_delete",
                        onClick = onDelete
                    )
                }
                if (canReport) {
                    ActionSheetRow(
                        icon = Icons.Rounded.Flag,
                        label = "Report",
                        tint = palette.warning,
                        tag = "chat_action_report",
                        onClick = onReport
                    )
                }
            }
        }
    }
}

@Composable
private fun ActionSheetRow(
    icon: ImageVector,
    label: String,
    tint: Color,
    tag: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 46.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(19.dp)
        )
        Text(
            text = label,
            color = tint,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
internal fun ChatForwardDialog(
    isAdminMode: Boolean,
    adminConversations: List<ChatPrivateConversation>,
    palette: ChatPalette,
    onDismiss: () -> Unit,
    onForwardToPublic: () -> Unit,
    onForwardToUserPrivate: () -> Unit,
    onForwardToAdminConversation: (ChatPrivateConversation) -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = palette.surface,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("chat_forward_dialog")
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "Forward to",
                    color = palette.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
                ActionSheetRow(
                    icon = Icons.Rounded.Public,
                    label = "Public",
                    tint = palette.accent,
                    tag = "chat_forward_target_public",
                    onClick = onForwardToPublic
                )
                if (!isAdminMode) {
                    ActionSheetRow(
                        icon = Icons.Rounded.Lock,
                        label = "Admin (Private)",
                        tint = palette.adminAccent,
                        tag = "chat_forward_target_private",
                        onClick = onForwardToUserPrivate
                    )
                } else if (adminConversations.isNotEmpty()) {
                    HorizontalDivider(color = palette.divider, thickness = 0.5.dp)
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp)
                    ) {
                        items(adminConversations, key = { it.id }) { conv ->
                            ActionSheetRow(
                                icon = Icons.Rounded.Lock,
                                label = conv.userDisplayName,
                                tint = palette.textPrimary,
                                tag = "chat_forward_target_${conv.id}",
                                onClick = { onForwardToAdminConversation(conv) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ChatAttachmentPreviewDialog(
    attachment: ChatAttachment,
    palette: ChatPalette,
    onDismiss: () -> Unit,
    onDownload: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = Color.Black,
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .clip(RoundedCornerShape(16.dp))
                .testTag("chat_attachment_preview_dialog")
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = attachment.fileName,
                        color = Color.White,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Row {
                        IconButton(
                            onClick = onDownload,
                            modifier = Modifier.testTag("chat_attachment_download_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = "Download",
                                tint = palette.accent
                            )
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Close",
                                tint = Color.White
                            )
                        }
                    }
                }
                if (!attachment.signedUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = attachment.signedUrl,
                        contentDescription = attachment.fileName,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 200.dp, max = 460.dp)
                            .clip(RoundedCornerShape(10.dp))
                    )
                }
            }
        }
    }
}

@Composable
internal fun ChatAdminReportsDialog(
    reports: List<ChatReportItem>,
    palette: ChatPalette,
    onDismiss: () -> Unit,
    onResolveReport: (reportId: String, status: String, deleteMessage: Boolean, muteSender: Boolean) -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = palette.surface,
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .heightIn(max = 520.dp)
                .testTag("chat_admin_reports_dialog")
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Reports",
                        color = palette.textPrimary,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close",
                            tint = palette.textMuted
                        )
                    }
                }
                HorizontalDivider(color = palette.divider, thickness = 0.5.dp)
                if (reports.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text("No reports", color = palette.textMuted, fontSize = 13.sp)
                    }
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth()) {
                        items(reports, key = { it.id }) { report ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = report.reason,
                                        color = palette.textPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = report.status,
                                        color = if (report.status == "open") palette.warning else palette.textMuted,
                                        fontSize = 11.sp
                                    )
                                }
                                if (report.status == "open") {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        TextButton(
                                            onClick = { onResolveReport(report.id, "dismissed", false, false) },
                                            modifier = Modifier.testTag("chat_report_dismiss_${report.id}")
                                        ) {
                                            Text("Dismiss", color = palette.textSecondary, fontSize = 12.sp)
                                        }
                                        TextButton(
                                            onClick = { onResolveReport(report.id, "actioned", true, false) },
                                            modifier = Modifier.testTag("chat_report_delete_${report.id}")
                                        ) {
                                            Text("Delete", color = palette.error, fontSize = 12.sp)
                                        }
                                        TextButton(
                                            onClick = { onResolveReport(report.id, "actioned", true, true) },
                                            modifier = Modifier.testTag("chat_report_mute_${report.id}")
                                        ) {
                                            Text("Delete & Mute", color = palette.error, fontSize = 12.sp)
                                        }
                                    }
                                }
                            }
                            HorizontalDivider(color = palette.divider, thickness = 0.5.dp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ChatConfirmDeleteDialog(
    title: String,
    message: String,
    confirmLabel: String = "Delete",
    palette: ChatPalette,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surface,
        titleContentColor = palette.textPrimary,
        textContentColor = palette.textSecondary,
        title = {
            Text(
                text = title,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.5.sp,
                modifier = Modifier.testTag("chat_confirm_delete_dialog")
            )
        },
        text = { Text(text = message, fontSize = 13.sp, lineHeight = 18.sp) },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.error,
                    contentColor = Color.White
                ),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.testTag("chat_confirm_delete_button")
            ) {
                Text(confirmLabel, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("chat_cancel_delete_button")
            ) {
                Text("Cancel", color = palette.textSecondary)
            }
        }
    )
}

@Composable
internal fun ChatReportDialog(
    palette: ChatPalette,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit
) {
    var reason by remember { mutableStateOf("Spam") }
    val presets = listOf("Spam", "Inappropriate", "Harassment", "Misinformation")

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = palette.surface,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("chat_report_dialog")
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Report",
                    color = palette.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
                presets.forEach { preset ->
                    val selected = reason == preset
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) palette.warning.copy(alpha = 0.16f) else palette.surfaceElevated)
                            .clickable { reason = preset }
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = preset,
                            color = if (selected) palette.warning else palette.textPrimary,
                            fontSize = 13.sp
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) { Text("Cancel", color = palette.textSecondary) }
                    Spacer(modifier = Modifier.width(6.dp))
                    Button(
                        onClick = { onSubmit(reason.ifBlank { "Inappropriate" }) },
                        colors = ButtonDefaults.buttonColors(containerColor = palette.warning, contentColor = Color.Black),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.testTag("chat_report_submit_button")
                    ) {
                        Text("Submit", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ChatEditNameDialog(
    currentName: String,
    palette: ChatPalette,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var draft by remember(currentName) { mutableStateOf(currentName) }
    val trimmed = draft.trim()
    val reserved = ChatNameValidator.isReservedAdminDisplayName(trimmed)

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = palette.surface,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("chat_edit_name_dialog")
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Display Name",
                    color = palette.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
                OutlinedTextField(
                    value = draft,
                    onValueChange = { if (it.length <= 40) draft = it },
                    singleLine = true,
                    placeholder = { Text("Display name") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = palette.accent,
                        unfocusedBorderColor = palette.divider,
                        focusedTextColor = palette.textPrimary,
                        unfocusedTextColor = palette.textPrimary
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("chat_edit_name_input")
                )
                if (reserved) {
                    Text(
                        text = "Reserved for Admin",
                        color = palette.error,
                        fontSize = 11.5.sp
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) { Text("Cancel", color = palette.textSecondary) }
                    Spacer(modifier = Modifier.width(6.dp))
                    Button(
                        onClick = { onSave(trimmed) },
                        enabled = trimmed.length >= 2 && !reserved,
                        colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color.White),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.testTag("chat_edit_name_save_button")
                    ) {
                        Text("Save", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}
