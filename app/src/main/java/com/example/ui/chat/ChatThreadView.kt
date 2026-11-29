package com.example.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.AttachFile
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.chat.ChatAttachment
import com.example.chat.ChatMessage
import com.example.chat.ChatPrivateConversation
import com.example.chat.ChatTypingUser
import com.example.chat.PendingChatAttachment
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
internal fun ChatThreadView(
    isPublicRoom: Boolean,
    isAdminMode: Boolean,
    userInstallationId: String,
    messages: List<ChatMessage>,
    searchQuery: String,
    typingUsers: List<ChatTypingUser>,
    privateConversation: ChatPrivateConversation?,
    isLoading: Boolean,
    isSending: Boolean,
    replyingTo: ChatMessage?,
    editingMessage: ChatMessage?,
    pendingAttachment: PendingChatAttachment?,
    palette: ChatPalette,
    onMessageClick: (ChatMessage) -> Unit,
    onAttachmentClick: (ChatAttachment) -> Unit,
    onSendMessage: (content: String, asAnnouncement: Boolean, asPinned: Boolean) -> Unit,
    onSubmitEdit: (String) -> Unit,
    onCancelReplyOrEdit: () -> Unit,
    onClearPendingAttachment: () -> Unit,
    onAttachImageClick: () -> Unit,
    onAttachDocumentClick: () -> Unit,
    onTypingChanged: (Boolean) -> Unit,
    onAdminTogglePinConversation: () -> Unit,
    onAdminChangeStatus: (String) -> Unit,
    onAdminRequestDeleteConversation: () -> Unit
) {
    val q = searchQuery.trim().lowercase(Locale.US)
    val visibleMessages = remember(messages, q) {
        if (q.isEmpty()) messages
        else messages.filter {
            it.content.lowercase(Locale.US).contains(q) ||
                it.senderName.lowercase(Locale.US).contains(q)
        }
    }
    val pinnedMessages = remember(messages) {
        messages.filter { it.isPinned && !it.isDeleted }
    }
    val listState = rememberLazyListState()
    var composerText by remember { mutableStateOf("") }
    var postAsAnnouncement by remember { mutableStateOf(false) }
    var postAsPinned by remember { mutableStateOf(false) }
    var showAttachMenu by remember { mutableStateOf(false) }

    LaunchedEffect(editingMessage?.id) {
        if (editingMessage != null) {
            composerText = editingMessage.content
        }
    }

    LaunchedEffect(visibleMessages.size) {
        if (visibleMessages.isNotEmpty()) {
            listState.animateScrollToItem(visibleMessages.lastIndex)
        }
    }

    // Real debounced typing indicator (never fabricated)
    LaunchedEffect(composerText) {
        if (composerText.isNotBlank() && editingMessage == null) {
            onTypingChanged(true)
            delay(3500L)
            onTypingChanged(false)
        } else {
            onTypingChanged(false)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Slim Admin Controls Bar for Private Conversation (Pin / Status / Delete including Pinned)
        if (isAdminMode && !isPublicRoom && privateConversation != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.surface)
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .testTag("chat_admin_private_controls"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf("open" to "Open", "in_progress" to "In Progress", "resolved" to "Resolved").forEach { (key, label) ->
                        val selected = privateConversation.status == key
                        Text(
                            text = label,
                            color = if (selected) palette.accent else palette.textMuted,
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            modifier = Modifier
                                .clip(RoundedCornerShape(7.dp))
                                .background(
                                    if (selected) palette.accent.copy(alpha = 0.16f)
                                    else Color.Transparent
                                )
                                .clickable { onAdminChangeStatus(key) }
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                                .testTag("chat_admin_status_$key")
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onAdminTogglePinConversation,
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("chat_admin_pin_conv_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PushPin,
                            contentDescription = if (privateConversation.isPinned) "Unpin" else "Pin",
                            tint = if (privateConversation.isPinned) palette.warning else palette.textMuted,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                    IconButton(
                        onClick = onAdminRequestDeleteConversation,
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("chat_admin_delete_conv_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteForever,
                            contentDescription = "Delete conversation",
                            tint = palette.error,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
            HorizontalDivider(color = palette.divider, thickness = 0.5.dp)
        }

        // Ultra-slim Pinned Message Bar (only when pinned messages exist)
        if (pinnedMessages.isNotEmpty()) {
            val latestPinned = pinnedMessages.last()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.pinnedBg)
                    .padding(horizontal = 14.dp, vertical = 7.dp)
                    .testTag("chat_pinned_banner"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.PushPin,
                    contentDescription = "Pinned",
                    tint = palette.warning,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = latestPinned.content,
                    color = palette.textPrimary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (pinnedMessages.size > 1) {
                    Text(
                        text = "+${pinnedMessages.size - 1}",
                        color = palette.warning,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            HorizontalDivider(color = palette.divider, thickness = 0.5.dp)
        }

        // Messages List with Date Separators
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            if (isLoading && visibleMessages.isEmpty()) {
                CircularProgressIndicator(
                    color = palette.accent,
                    strokeWidth = 2.dp,
                    modifier = Modifier
                        .size(26.dp)
                        .align(Alignment.Center)
                )
            } else if (visibleMessages.isEmpty()) {
                Text(
                    text = if (q.isNotEmpty()) "No matching messages" else "No messages",
                    color = palette.textMuted,
                    fontSize = 13.sp,
                    modifier = Modifier.align(Alignment.Center)
                )
            } else {
                val isConvPinned = !isPublicRoom && (privateConversation?.isPinned == true)
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("chat_messages_list"),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    itemsIndexed(
                        items = visibleMessages,
                        key = { _, m -> m.id }
                    ) { index, msg ->
                        val dateLabel = formatChatDateSeparator(msg.createdAtIso)
                        val prevLabel = if (index > 0) {
                            formatChatDateSeparator(visibleMessages[index - 1].createdAtIso)
                        } else ""
                        if (dateLabel.isNotEmpty() && dateLabel != prevLabel) {
                            ChatDateSeparator(label = dateLabel, palette = palette)
                        }

                        val isOwn = if (isAdminMode) {
                            msg.isAdmin
                        } else {
                            !msg.isAdmin && msg.senderInstallationId == userInstallationId
                        }

                        ChatMessageBubble(
                            message = msg,
                            isOwnMessage = isOwn,
                            showSenderHeader = isPublicRoom,
                            isConversationPinned = isConvPinned,
                            palette = palette,
                            onClick = { onMessageClick(msg) },
                            onAttachmentClick = onAttachmentClick
                        )
                    }

                    val typingText = formatTypingSummary(typingUsers)
                    if (!typingText.isNullOrBlank()) {
                        item(key = "typing_indicator") {
                            Text(
                                text = typingText,
                                color = palette.accent,
                                fontSize = 11.5.sp,
                                fontStyle = FontStyle.Italic,
                                modifier = Modifier
                                    .padding(horizontal = 6.dp, vertical = 4.dp)
                                    .testTag("chat_typing_indicator")
                            )
                        }
                    }
                }
            }
        }

        // Reply / Edit Context Strip
        if (replyingTo != null || editingMessage != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.surface)
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (editingMessage != null) "Edit" else replyingTo?.senderName.orEmpty(),
                        color = palette.accent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = (editingMessage ?: replyingTo)?.content.orEmpty(),
                        color = palette.textSecondary,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = {
                        if (editingMessage != null) composerText = ""
                        onCancelReplyOrEdit()
                    },
                    modifier = Modifier.size(30.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Cancel",
                        tint = palette.textMuted,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        // Pending Attachment Strip
        if (pendingAttachment != null && editingMessage == null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.surfaceElevated)
                    .padding(horizontal = 14.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${pendingAttachment.fileName} (${(pendingAttachment.sizeBytes / 1024).coerceAtLeast(1)} KB)",
                    color = palette.textPrimary,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onClearPendingAttachment, modifier = Modifier.size(28.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Remove attachment",
                        tint = palette.textMuted,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
        }

        // Compact Admin Public Options (Notice / Pin)
        if (isAdminMode && isPublicRoom && editingMessage == null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Notice",
                    color = if (postAsAnnouncement) palette.adminAccent else palette.textMuted,
                    fontSize = 11.sp,
                    fontWeight = if (postAsAnnouncement) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(
                            if (postAsAnnouncement) palette.adminAccent.copy(alpha = 0.16f)
                            else palette.surface
                        )
                        .clickable { postAsAnnouncement = !postAsAnnouncement }
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                        .testTag("chat_admin_notice_toggle")
                )
                Text(
                    text = "Pin",
                    color = if (postAsPinned) palette.warning else palette.textMuted,
                    fontSize = 11.sp,
                    fontWeight = if (postAsPinned) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier
                        .clip(RoundedCornerShape(7.dp))
                        .background(
                            if (postAsPinned) palette.warning.copy(alpha = 0.16f)
                            else palette.surface
                        )
                        .clickable { postAsPinned = !postAsPinned }
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                        .testTag("chat_admin_pin_toggle")
                )
            }
        }

        HorizontalDivider(color = palette.divider, thickness = 0.5.dp)

        // Compact Telegram-Style Bottom Composer
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.background)
                .padding(horizontal = 8.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (editingMessage == null) {
                Box {
                    IconButton(
                        onClick = { showAttachMenu = true },
                        modifier = Modifier.testTag("chat_attach_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "Attach",
                            tint = palette.textSecondary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = showAttachMenu,
                        onDismissRequest = { showAttachMenu = false },
                        modifier = Modifier.background(palette.surface)
                    ) {
                        DropdownMenuItem(
                            text = { Text("Photo", color = palette.textPrimary, fontSize = 13.sp) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.AddPhotoAlternate,
                                    contentDescription = "Photo",
                                    tint = palette.accent,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            onClick = {
                                showAttachMenu = false
                                onAttachImageClick()
                            },
                            modifier = Modifier.testTag("chat_attach_photo_item")
                        )
                        DropdownMenuItem(
                            text = { Text("Document", color = palette.textPrimary, fontSize = 13.sp) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.AttachFile,
                                    contentDescription = "Document",
                                    tint = palette.adminAccent,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            onClick = {
                                showAttachMenu = false
                                onAttachDocumentClick()
                            },
                            modifier = Modifier.testTag("chat_attach_doc_item")
                        )
                    }
                }
            }

            OutlinedTextField(
                value = composerText,
                onValueChange = { if (it.length <= 2000) composerText = it },
                placeholder = {
                    Text(
                        text = if (editingMessage != null) "Edit" else "Message",
                        color = palette.textMuted,
                        fontSize = 13.5.sp
                    )
                },
                maxLines = 4,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Color.Transparent,
                    unfocusedBorderColor = Color.Transparent,
                    focusedContainerColor = palette.surface,
                    unfocusedContainerColor = palette.surface,
                    focusedTextColor = palette.textPrimary,
                    unfocusedTextColor = palette.textPrimary
                ),
                shape = RoundedCornerShape(22.dp),
                modifier = Modifier
                    .weight(1f)
                    .testTag("chat_message_input")
            )

            val canSend = composerText.trim().isNotEmpty() || (pendingAttachment != null && editingMessage == null)
            Surface(
                shape = CircleShape,
                color = if (canSend) palette.accent else palette.surfaceElevated,
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .clickable(enabled = canSend && !isSending) {
                        val textToSend = composerText.trim()
                        composerText = ""
                        onTypingChanged(false)
                        if (editingMessage != null) {
                            onSubmitEdit(textToSend)
                        } else {
                            onSendMessage(textToSend, postAsAnnouncement, postAsPinned)
                            postAsAnnouncement = false
                            postAsPinned = false
                        }
                    }
                    .testTag("chat_send_button")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (isSending) {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(17.dp)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Send,
                            contentDescription = "Send",
                            tint = if (canSend) Color.White else palette.textMuted,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}
