package com.example.ui.chat

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import android.util.Base64
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.automirrored.rounded.Forward
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Done
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.chat.ChatAttachment
import com.example.chat.ChatMessage
import com.example.chat.ChatRetentionFormatter
import com.example.chat.ChatTypingUser
import com.example.chat.PendingChatAttachment
import com.example.ui.theme.CtecsTheme
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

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
                surface = Color(0xFF0E1015),
                surfaceElevated = Color(0xFF171A22),
                ownBubble = Color(0xFF2563EB),
                ownText = Color(0xFFFFFFFF),
                otherBubble = Color(0xFF151820),
                adminBubble = Color(0xFF11241E),
                pinnedBg = Color(0xFF14130D),
                textPrimary = Color(0xFFF5F7FB),
                textSecondary = Color(0xFF9EA8BC),
                textMuted = Color(0xFF646E82),
                accent = Color(0xFF3B82F6),
                adminAccent = Color(0xFF10B981),
                success = Color(0xFF22C55E),
                warning = Color(0xFFF59E0B),
                error = Color(0xFFEF4444),
                divider = Color(0xFF1A1E28)
            )
        } else {
            ChatPalette(
                isDark = false,
                background = Color(0xFFFFFFFF),
                surface = Color(0xFFF6F7FA),
                surfaceElevated = Color(0xFFEDF0F5),
                ownBubble = Color(0xFF2563EB),
                ownText = Color(0xFFFFFFFF),
                otherBubble = Color(0xFFF1F4F9),
                adminBubble = Color(0xFFECFDF5),
                pinnedBg = Color(0xFFFEFCE8),
                textPrimary = Color(0xFF0F172A),
                textSecondary = Color(0xFF475569),
                textMuted = Color(0xFF64748B),
                accent = Color(0xFF2563EB),
                adminAccent = Color(0xFF059669),
                success = Color(0xFF16A34A),
                warning = Color(0xFFD97706),
                error = Color(0xFFDC2626),
                divider = Color(0xFFE8ECF2)
            )
        }
    }
}

internal fun formatChatTimeOnly(iso: String?): String {
    val ms = ChatRetentionFormatter.parseIsoEpochMs(iso) ?: return ""
    return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))
}

internal fun formatChatListTime(iso: String?): String {
    val ms = ChatRetentionFormatter.parseIsoEpochMs(iso) ?: return ""
    val now = Calendar.getInstance()
    val msg = Calendar.getInstance().apply { timeInMillis = ms }
    val sameYear = now.get(Calendar.YEAR) == msg.get(Calendar.YEAR)
    val dayDiff = now.get(Calendar.DAY_OF_YEAR) - msg.get(Calendar.DAY_OF_YEAR)
    return when {
        sameYear && dayDiff == 0 -> SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))
        sameYear && dayDiff == 1 -> "Yesterday"
        else -> SimpleDateFormat("dd MMM", Locale.getDefault()).format(Date(ms))
    }
}

internal fun formatChatDateSeparator(iso: String?): String {
    val ms = ChatRetentionFormatter.parseIsoEpochMs(iso) ?: return ""
    val now = Calendar.getInstance()
    val msg = Calendar.getInstance().apply { timeInMillis = ms }
    val sameYear = now.get(Calendar.YEAR) == msg.get(Calendar.YEAR)
    val dayDiff = now.get(Calendar.DAY_OF_YEAR) - msg.get(Calendar.DAY_OF_YEAR)
    return when {
        sameYear && dayDiff == 0 -> "Today"
        sameYear && dayDiff == 1 -> "Yesterday"
        else -> SimpleDateFormat("dd MMM", Locale.getDefault()).format(Date(ms))
    }
}

internal fun formatTypingSummary(typingUsers: List<ChatTypingUser>): String? {
    if (typingUsers.isEmpty()) return null
    val names = typingUsers.map { if (it.isAdmin) "Admin" else it.displayName }.distinct()
    return when (names.size) {
        0 -> null
        1 -> "${names[0]} typing..."
        2 -> "${names[0]}, ${names[1]} typing..."
        else -> "${names[0]} +${names.size - 1} typing..."
    }
}

@Composable
internal fun ChatDateSeparator(
    label: String,
    palette: ChatPalette
) {
    if (label.isBlank()) return
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
            .testTag("chat_date_separator_$label"),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = CircleShape,
            color = palette.surfaceElevated.copy(alpha = 0.85f)
        ) {
            Text(
                text = label,
                color = palette.textMuted,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
            )
        }
    }
}

@Composable
internal fun ChatMessageBubble(
    message: ChatMessage,
    isOwnMessage: Boolean,
    showSenderHeader: Boolean,
    isConversationPinned: Boolean,
    palette: ChatPalette,
    onClick: () -> Unit,
    onAttachmentClick: (ChatAttachment) -> Unit = {}
) {
    val alignment = if (isOwnMessage) Alignment.End else Alignment.Start
    val bubbleColor = when {
        message.isDeleted -> palette.surfaceElevated.copy(alpha = 0.55f)
        isOwnMessage -> palette.ownBubble
        message.isAdmin -> palette.adminBubble
        else -> palette.otherBubble
    }
    val primaryText = if (isOwnMessage && !message.isDeleted) palette.ownText else palette.textPrimary
    val metaText = if (isOwnMessage && !message.isDeleted) {
        palette.ownText.copy(alpha = 0.72f)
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
            .padding(vertical = 1.5.dp),
        horizontalAlignment = alignment
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 16.dp,
                topEnd = 16.dp,
                bottomStart = if (isOwnMessage) 16.dp else 4.dp,
                bottomEnd = if (isOwnMessage) 4.dp else 16.dp
            ),
            color = bubbleColor,
            modifier = Modifier
                .widthIn(min = 84.dp, max = 304.dp)
                .clip(RoundedCornerShape(16.dp))
                .clickable(onClick = onClick)
                .testTag("chat_message_bubble_${message.id}")
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                // Sender Header (only when needed: incoming public messages or Admin badges)
                if ((showSenderHeader && !isOwnMessage) || message.isAdmin || message.isPinned) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (!isOwnMessage || message.isAdmin) {
                            Text(
                                text = message.senderName,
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
                        }
                        if (message.isAdmin) {
                            Text(
                                text = if (message.isAnnouncement) "Notice" else "Admin",
                                color = if (isOwnMessage) palette.ownText.copy(alpha = 0.9f) else palette.adminAccent,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(
                                        if (isOwnMessage) Color.White.copy(alpha = 0.18f)
                                        else palette.adminAccent.copy(alpha = 0.16f)
                                    )
                                    .padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                        if (message.isPinned) {
                            Icon(
                                imageVector = Icons.Rounded.PushPin,
                                contentDescription = "Pinned",
                                tint = if (isOwnMessage) palette.ownText.copy(alpha = 0.85f) else palette.warning,
                                modifier = Modifier.size(11.dp)
                            )
                        }
                    }
                }

                // Forwarded Header
                if (!message.forwardedFromSender.isNullOrBlank() && !message.isDeleted) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.testTag("chat_forwarded_label_${message.id}")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Forward,
                            contentDescription = "Forwarded",
                            tint = metaText,
                            modifier = Modifier.size(11.dp)
                        )
                        Text(
                            text = "Forwarded from ${message.forwardedFromSender}",
                            color = metaText,
                            fontSize = 10.sp,
                            fontStyle = FontStyle.Italic,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // Reply Quote Bar
                if (!message.replyPreviewText.isNullOrBlank() && !message.isDeleted) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (isOwnMessage) Color.Black.copy(alpha = 0.18f)
                                else palette.surfaceElevated.copy(alpha = 0.9f)
                            )
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .width(2.5.dp)
                                .height(22.dp)
                                .background(
                                    if (isOwnMessage) palette.ownText.copy(alpha = 0.75f) else palette.accent,
                                    CircleShape
                                )
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Column {
                            Text(
                                text = message.replyPreviewSender ?: "Reply",
                                color = if (isOwnMessage) palette.ownText.copy(alpha = 0.9f) else palette.accent,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                            Text(
                                text = message.replyPreviewText,
                                color = metaText,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                // Attachments (Images with Preview + Downloadable Documents)
                if (message.attachments.isNotEmpty() && !message.isDeleted) {
                    message.attachments.forEach { att ->
                        if (att.mimeType.startsWith("image/") && !att.signedUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = att.signedUrl,
                                contentDescription = att.fileName,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 108.dp, max = 196.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onAttachmentClick(att) }
                                    .testTag("chat_attachment_image_${att.id}")
                            )
                        } else {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(9.dp))
                                    .background(
                                        if (isOwnMessage) Color.Black.copy(alpha = 0.18f)
                                        else palette.surfaceElevated
                                    )
                                    .clickable { onAttachmentClick(att) }
                                    .padding(horizontal = 9.dp, vertical = 7.dp)
                                    .testTag("chat_attachment_doc_${att.id}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AttachFile,
                                    contentDescription = "Document",
                                    tint = primaryText,
                                    modifier = Modifier.size(15.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = att.fileName,
                                        color = primaryText,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (att.sizeBytes > 0) {
                                        Text(
                                            text = "${(att.sizeBytes / 1024).coerceAtLeast(1)} KB",
                                            color = metaText,
                                            fontSize = 9.5.sp
                                        )
                                    }
                                }
                                Icon(
                                    imageVector = Icons.Rounded.Download,
                                    contentDescription = "Download",
                                    tint = metaText,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                    }
                }

                // Message Content
                Text(
                    text = if (message.isDeleted) "Message deleted" else message.content,
                    color = if (message.isDeleted) palette.textMuted else primaryText,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    fontStyle = if (message.isDeleted) FontStyle.Italic else FontStyle.Normal
                )

                // Minimal Footer (Retention / Edited / Time / Real Delivery & Read Receipt)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!message.isDeleted) {
                        Text(
                            text = if (message.isPendingOffline) "Queued" else remainingLabel,
                            color = if (message.isPinned || isConversationPinned) {
                                if (isOwnMessage) palette.ownText.copy(alpha = 0.85f) else palette.warning
                            } else {
                                metaText
                            },
                            fontSize = 9.5.sp,
                            modifier = Modifier.testTag("chat_expiry_${message.id}")
                        )
                    } else {
                        Spacer(modifier = Modifier.width(1.dp))
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        if (message.isEdited && !message.isDeleted) {
                            Text(
                                text = "edited",
                                color = metaText,
                                fontSize = 9.5.sp,
                                fontStyle = FontStyle.Italic
                            )
                        }
                        Text(
                            text = formatChatTimeOnly(message.createdAtIso),
                            color = metaText,
                            fontSize = 9.5.sp
                        )
                        if (isOwnMessage && !message.isDeleted) {
                            val statusIcon = when {
                                message.isPendingOffline -> Icons.Rounded.Schedule
                                message.isReadByRecipient -> Icons.Rounded.DoneAll
                                else -> Icons.Rounded.Done
                            }
                            val statusDesc = when {
                                message.isPendingOffline -> "Pending"
                                message.isReadByRecipient -> "Read"
                                else -> "Sent"
                            }
                            Icon(
                                imageVector = statusIcon,
                                contentDescription = statusDesc,
                                tint = if (message.isReadByRecipient) Color(0xFF93C5FD) else metaText,
                                modifier = Modifier
                                    .size(12.dp)
                                    .testTag("chat_receipt_${message.id}_$statusDesc")
                            )
                        }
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

internal fun encodeDocumentUriToPendingAttachment(
    context: Context,
    uri: Uri
): PendingChatAttachment? {
    return runCatching {
        val cr = context.contentResolver
        var fileName = "document"
        cr.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) {
                fileName = cursor.getString(idx)?.takeIf { it.isNotBlank() } ?: fileName
            }
        }
        val lower = fileName.lowercase(Locale.US)
        val detectedMime = (cr.getType(uri) ?: "").lowercase(Locale.US)
        val mime = when {
            detectedMime.startsWith("image/") -> return encodeImageUriToPendingAttachment(context, uri)
            lower.endsWith(".pdf") || detectedMime == "application/pdf" -> "application/pdf"
            lower.endsWith(".txt") || detectedMime == "text/plain" -> "text/plain"
            lower.endsWith(".kml") -> "application/vnd.google-earth.kml+xml"
            lower.endsWith(".kmz") -> "application/vnd.google-earth.kmz"
            lower.endsWith(".zip") || detectedMime == "application/zip" -> "application/zip"
            else -> return null
        }

        val bytes = cr.openInputStream(uri)?.use { it.readBytes() } ?: return null
        if (bytes.isEmpty() || bytes.size > 1_500_000) return null

        PendingChatAttachment(
            fileName = fileName.take(60),
            mimeType = mime,
            base64Data = Base64.encodeToString(bytes, Base64.NO_WRAP),
            sizeBytes = bytes.size
        )
    }.getOrNull()
}

internal fun downloadChatAttachment(context: Context, attachment: ChatAttachment): Boolean {
    val url = attachment.signedUrl?.takeIf { it.startsWith("https://") } ?: return false
    return runCatching {
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
        if (dm != null) {
            val req = DownloadManager.Request(Uri.parse(url))
                .setTitle(attachment.fileName)
                .setMimeType(attachment.mimeType)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, attachment.fileName)
            dm.enqueue(req)
            true
        } else {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }
    }.getOrElse {
        runCatching {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
