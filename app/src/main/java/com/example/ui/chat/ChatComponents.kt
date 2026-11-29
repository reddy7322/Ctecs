package com.example.ui.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import com.example.chat.ChatMessage
import com.example.chat.ChatRetentionFormatter
import com.example.chat.PendingChatAttachment
import com.example.ui.theme.CtecsTheme
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

internal data class ChatPalette(
    val isDark: Boolean,
    val background: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val ownBubble: Color,
    val ownText: Color,
    val otherBubble: Color,
    val adminBubble: Color,
    val pinnedBg: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val accent: Color,
    val adminAccent: Color,
    val success: Color,
    val warning: Color,
    val error: Color,
    val divider: Color
)

@Composable
internal fun rememberChatPalette(): ChatPalette {
    val isDark = CtecsTheme.colors.isDark
    return remember(isDark) {
        if (isDark) {
            ChatPalette(
                isDark = true,
                background = Color(0xFF000000),
                surface = Color(0xFF0D0F14),
                surfaceElevated = Color(0xFF161922),
                ownBubble = Color(0xFF1D4ED8),
                ownText = Color(0xFFFFFFFF),
                otherBubble = Color(0xFF14171F),
                adminBubble = Color(0xFF17223B),
                pinnedBg = Color(0xFF1B1912),
                textPrimary = Color(0xFFF3F6FC),
                textSecondary = Color(0xFFA6B0C3),
                textMuted = Color(0xFF6B7487),
                accent = Color(0xFF5B8DEF),
                adminAccent = Color(0xFF34D399),
                success = Color(0xFF22C55E),
                warning = Color(0xFFFBBF24),
                error = Color(0xFFEF4444),
                divider = Color(0xFF1C202B)
            )
        } else {
            ChatPalette(
                isDark = false,
                background = Color(0xFFF8FAFC),
                surface = Color(0xFFFFFFFF),
                surfaceElevated = Color(0xFFF1F5F9),
                ownBubble = Color(0xFF2563EB),
                ownText = Color(0xFFFFFFFF),
                otherBubble = Color(0xFFFFFFFF),
                adminBubble = Color(0xFFECFDF5),
                pinnedBg = Color(0xFFFFFBEB),
                textPrimary = Color(0xFF0F172A),
                textSecondary = Color(0xFF475569),
                textMuted = Color(0xFF64748B),
                accent = Color(0xFF2563EB),
                adminAccent = Color(0xFF059669),
                success = Color(0xFF16A34A),
                warning = Color(0xFFD97706),
                error = Color(0xFFDC2626),
                divider = Color(0xFFE2E8F0)
            )
        }
    }
}

internal fun formatChatTimestamp(iso: String?): String {
    val ms = ChatRetentionFormatter.parseIsoEpochMs(iso) ?: return ""
    val nowCal = Calendar.getInstance()
    val msgCal = Calendar.getInstance().apply { timeInMillis = ms }
    val sameDay = nowCal.get(Calendar.YEAR) == msgCal.get(Calendar.YEAR) &&
        nowCal.get(Calendar.DAY_OF_YEAR) == msgCal.get(Calendar.DAY_OF_YEAR)
    val pattern = if (sameDay) "HH:mm" else "dd MMM, HH:mm"
    return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(ms))
}

@Composable
internal fun ChatMessageBubble(
    message: ChatMessage,
    isOwnMessage: Boolean,
    isConversationPinned: Boolean,
    palette: ChatPalette,
    onClick: () -> Unit
) {
    val alignment = if (isOwnMessage) Alignment.End else Alignment.Start
    val bubbleColor = when {
        message.isDeleted -> palette.surfaceElevated.copy(alpha = 0.65f)
        isOwnMessage -> palette.ownBubble
        message.isAdmin -> palette.adminBubble
        else -> palette.otherBubble
    }
    val primaryTextColor = if (isOwnMessage && !message.isDeleted) palette.ownText else palette.textPrimary
    val metaTextColor = if (isOwnMessage && !message.isDeleted) {
        palette.ownText.copy(alpha = 0.78f)
    } else {
        palette.textMuted
    }
    val remainingLabel = remember(message.expiresAtIso, message.isPinned, isConversationPinned) {
        ChatRetentionFormatter.formatRemainingTime(
            expiresAtIso = message.expiresAtIso,
            isPinned = message.isPinned,
            isConversationPinned = isConversationPinned
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalAlignment = alignment
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 14.dp,
                topEnd = 14.dp,
                bottomStart = if (isOwnMessage) 14.dp else 4.dp,
                bottomEnd = if (isOwnMessage) 4.dp else 14.dp
            ),
            color = bubbleColor,
            modifier = Modifier
                .widthIn(min = 96.dp, max = 300.dp)
                .clip(RoundedCornerShape(14.dp))
                .clickable(onClick = onClick)
                .testTag("chat_message_bubble_${message.id}")
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                // Sender Header Row
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    if (message.isAdmin) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = "Admin",
                            tint = if (isOwnMessage) palette.ownText else palette.adminAccent,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                    Text(
                        text = if (isOwnMessage) "${message.senderName} (You)" else message.senderName,
                        color = when {
                            isOwnMessage && !message.isDeleted -> palette.ownText.copy(alpha = 0.92f)
                            message.isAdmin -> palette.adminAccent
                            else -> palette.accent
                        },
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (message.isAdmin) {
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = palette.adminAccent.copy(alpha = 0.18f)
                        ) {
                            Text(
                                text = if (message.isAnnouncement) "NOTICE" else "ADMIN",
                                color = palette.adminAccent,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }
                    if (message.isPinned) {
                        Icon(
                            imageVector = Icons.Rounded.PushPin,
                            contentDescription = "Pinned",
                            tint = palette.warning,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                }

                // Reply Quote Preview
                if (!message.replyPreviewText.isNullOrBlank() && !message.isDeleted) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (isOwnMessage) Color.Black.copy(alpha = 0.18f) else palette.surfaceElevated
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(2.5.dp)
                                    .height(24.dp)
                                    .background(
                                        if (isOwnMessage) palette.ownText.copy(alpha = 0.7f) else palette.accent,
                                        CircleShape
                                    )
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Column {
                                Text(
                                    text = message.replyPreviewSender ?: "Reply",
                                    color = if (isOwnMessage) palette.ownText.copy(alpha = 0.85f) else palette.accent,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                                Text(
                                    text = message.replyPreviewText,
                                    color = metaTextColor,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                // Attachments
                if (message.attachments.isNotEmpty() && !message.isDeleted) {
                    message.attachments.forEach { att ->
                        if (att.mimeType.startsWith("image/") && !att.signedUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = att.signedUrl,
                                contentDescription = att.fileName,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 100.dp, max = 180.dp)
                                    .clip(RoundedCornerShape(10.dp))
                            )
                        } else {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (isOwnMessage) Color.Black.copy(alpha = 0.16f) else palette.surfaceElevated
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.AttachFile,
                                        contentDescription = "Attachment",
                                        tint = primaryTextColor,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Text(
                                        text = att.fileName,
                                        color = primaryTextColor,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                // Message Body
                Text(
                    text = if (message.isDeleted) "This message was deleted" else message.content,
                    color = if (message.isDeleted) palette.textMuted else primaryTextColor,
                    fontSize = 13.5.sp,
                    lineHeight = 18.sp,
                    fontStyle = if (message.isDeleted) FontStyle.Italic else FontStyle.Normal
                )

                // Footer Metadata Row (Edited, Time, Offline, 48h Remaining)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (message.isPendingOffline) {
                            Text(
                                text = "Queued offline",
                                color = palette.warning,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                        } else if (!message.isDeleted) {
                            Icon(
                                imageVector = if (message.isPinned || isConversationPinned) {
                                    Icons.Rounded.PushPin
                                } else {
                                    Icons.Rounded.Schedule
                                },
                                contentDescription = "Retention time",
                                tint = if (message.isPinned || isConversationPinned) palette.warning else metaTextColor,
                                modifier = Modifier.size(10.dp)
                            )
                            Text(
                                text = remainingLabel,
                                color = if (message.isPinned || isConversationPinned) palette.warning else metaTextColor,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.testTag("chat_expiry_${message.id}")
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (message.isEdited && !message.isDeleted) {
                            Text(
                                text = "(edited)",
                                color = metaTextColor,
                                fontSize = 9.5.sp,
                                fontStyle = FontStyle.Italic
                            )
                        }
                        Text(
                            text = formatChatTimestamp(message.createdAtIso),
                            color = metaTextColor,
                            fontSize = 9.5.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ChatMessageActionDialog(
    message: ChatMessage,
    isOwnMessage: Boolean,
    palette: ChatPalette,
    onDismiss: () -> Unit,
    onReply: () -> Unit,
    onCopy: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onReport: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = palette.surface,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("chat_message_action_dialog")
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = message.senderName,
                    color = palette.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
                if (!message.isDeleted) {
                    ActionSheetRow(
                        icon = Icons.AutoMirrored.Rounded.Reply,
                        label = "Reply",
                        tint = palette.textPrimary,
                        tag = "chat_action_reply",
                        onClick = onReply
                    )
                    ActionSheetRow(
                        icon = Icons.Rounded.ContentCopy,
                        label = "Copy text",
                        tint = palette.textPrimary,
                        tag = "chat_action_copy",
                        onClick = onCopy
                    )
                }
                if (isOwnMessage && !message.isDeleted && !message.isPendingOffline) {
                    ActionSheetRow(
                        icon = Icons.Rounded.Edit,
                        label = "Edit message",
                        tint = palette.accent,
                        tag = "chat_action_edit",
                        onClick = onEdit
                    )
                }
                if (isOwnMessage && !message.isPendingOffline) {
                    ActionSheetRow(
                        icon = Icons.Rounded.DeleteOutline,
                        label = "Delete message",
                        tint = palette.error,
                        tag = "chat_action_delete",
                        onClick = onDelete
                    )
                }
                if (!isOwnMessage && !message.isDeleted && !message.isAdmin) {
                    ActionSheetRow(
                        icon = Icons.Rounded.Flag,
                        label = "Report message",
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
            .padding(horizontal = 10.dp, vertical = 10.dp)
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
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Medium
        )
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
        text = {
            Text(text = message, fontSize = 13.sp, lineHeight = 18.sp)
        },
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
    var reason by remember { mutableStateOf("Spam or off-topic") }
    val presets = listOf("Spam or off-topic", "Inappropriate content", "Harassment", "Misinformation")

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = palette.surface,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("chat_report_dialog")
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Report Message",
                    color = palette.textPrimary,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
                presets.forEach { preset ->
                    val selected = reason == preset
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (selected) palette.warning.copy(alpha = 0.16f) else palette.surfaceElevated,
                        border = if (selected) BorderStroke(1.dp, palette.warning) else null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { reason = preset }
                    ) {
                        Text(
                            text = preset,
                            color = if (selected) palette.warning else palette.textPrimary,
                            fontSize = 12.5.sp,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                        )
                    }
                }
                OutlinedTextField(
                    value = reason,
                    onValueChange = { reason = it },
                    placeholder = { Text("Details...", fontSize = 12.sp) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = palette.accent,
                        unfocusedBorderColor = palette.divider,
                        focusedTextColor = palette.textPrimary,
                        unfocusedTextColor = palette.textPrimary
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Cancel", color = palette.textSecondary)
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Button(
                        onClick = { onSubmit(reason.ifBlank { "Inappropriate content" }) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.warning,
                            contentColor = Color.Black
                        ),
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
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = palette.surface,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("chat_edit_name_dialog")
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Update Display Name",
                    color = palette.textPrimary,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
                OutlinedTextField(
                    value = draft,
                    onValueChange = { if (it.length <= 40) draft = it },
                    singleLine = true,
                    placeholder = { Text("Your display name") },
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Cancel", color = palette.textSecondary)
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Button(
                        onClick = { onSave(draft.trim()) },
                        enabled = draft.trim().length >= 2,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.accent,
                            contentColor = Color.White
                        ),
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

internal fun encodeImageUriToPendingAttachment(
    context: Context,
    uri: Uri
): PendingChatAttachment? {
    return runCatching {
        val cr = context.contentResolver
        var fileName = "photo.jpg"
        cr.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) {
                fileName = cursor.getString(idx)?.takeIf { it.isNotBlank() } ?: fileName
            }
        }

        val rawBytes = cr.openInputStream(uri)?.use { it.readBytes() } ?: return null
        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) ?: return null
        val maxDim = 1080
        val scale = minOf(1f, maxDim.toFloat() / maxOf(decoded.width, decoded.height).coerceAtLeast(1))
        val targetBitmap = if (scale < 1f) {
            Bitmap.createScaledBitmap(
                decoded,
                (decoded.width * scale).toInt().coerceAtLeast(1),
                (decoded.height * scale).toInt().coerceAtLeast(1),
                true
            )
        } else {
            decoded
        }

        val out = ByteArrayOutputStream()
        var quality = 78
        targetBitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
        while (out.size() > 800_000 && quality > 35) {
            out.reset()
            quality -= 12
            targetBitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
        }
        if (targetBitmap !== decoded) targetBitmap.recycle()
        decoded.recycle()

        val jpegBytes = out.toByteArray()
        if (jpegBytes.size > 1_000_000) return null
        val cleanName = if (fileName.lowercase(Locale.US).endsWith(".jpg") ||
            fileName.lowercase(Locale.US).endsWith(".jpeg")
        ) fileName else "${fileName.substringBeforeLast('.')}.jpg"

        PendingChatAttachment(
            fileName = cleanName.take(60),
            mimeType = "image/jpeg",
            base64Data = Base64.encodeToString(jpegBytes, Base64.NO_WRAP),
            sizeBytes = jpegBytes.size
        )
    }.getOrNull()
}
