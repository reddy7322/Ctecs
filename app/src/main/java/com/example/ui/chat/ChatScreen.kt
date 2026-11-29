package com.example.ui.chat

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.chat.ChatMessage
import com.example.chat.ChatSection
import com.example.chat.PendingChatAttachment
import com.example.chat.UserChatUiState
import com.example.ui.MainViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@Composable
fun ChatScreen(
    viewModel: MainViewModel,
    onNavigateBack: () -> Unit
) {
    BackHandler { onNavigateBack() }
    val uiState by viewModel.userChatUiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // Live sync polling while the Chat screen is open
    LaunchedEffect(uiState.hasEnteredChat, uiState.activeSection) {
        if (uiState.hasEnteredChat) {
            viewModel.refreshCurrentChat(silent = false)
            while (true) {
                delay(4500L)
                viewModel.refreshCurrentChat(silent = true)
            }
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val encoded = withContext(Dispatchers.IO) {
                    encodeImageUriToPendingAttachment(context, uri)
                }
                if (encoded != null) {
                    viewModel.setChatPendingAttachment(encoded)
                } else {
                    viewModel.showToast("Could not attach image (max 1 MB)")
                }
            }
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.toggleChatNotifications(granted)
    }

    ChatScreenContent(
        uiState = uiState,
        onNavigateBack = onNavigateBack,
        onEnterChat = { viewModel.enterChat(it) },
        onSelectSection = { viewModel.setChatSection(it) },
        onRefresh = { viewModel.refreshCurrentChat(silent = false) },
        onSendMessage = { viewModel.sendChatMessage(it) },
        onSubmitEdit = { viewModel.submitEditChatMessage(it) },
        onStartReply = { viewModel.setChatReplyTo(it) },
        onStartEdit = { viewModel.startEditChatMessage(it) },
        onCancelReplyOrEdit = { viewModel.cancelChatReplyOrEdit() },
        onDeleteOwnMessage = { viewModel.deleteOwnChatMessage(it) },
        onDeleteOwnConversation = { viewModel.deleteOwnPrivateConversation() },
        onReportMessage = { msg, reason -> viewModel.reportChatMessage(msg, reason) },
        onAttachImageClick = {
            photoPickerLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        },
        onClearPendingAttachment = { viewModel.setChatPendingAttachment(null) },
        onToggleNotifications = { wantEnable ->
            if (wantEnable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                viewModel.toggleChatNotifications(wantEnable)
            }
        },
        onCopyFeedback = { viewModel.showToast("Message copied") }
    )
}

@Composable
fun ChatScreenContent(
    uiState: UserChatUiState,
    onNavigateBack: () -> Unit,
    onEnterChat: (String) -> Unit,
    onSelectSection: (ChatSection) -> Unit,
    onRefresh: () -> Unit,
    onSendMessage: (String) -> Unit,
    onSubmitEdit: (String) -> Unit,
    onStartReply: (ChatMessage) -> Unit,
    onStartEdit: (ChatMessage) -> Unit,
    onCancelReplyOrEdit: () -> Unit,
    onDeleteOwnMessage: (ChatMessage) -> Unit,
    onDeleteOwnConversation: () -> Unit,
    onReportMessage: (ChatMessage, String) -> Unit,
    onAttachImageClick: () -> Unit,
    onClearPendingAttachment: () -> Unit,
    onToggleNotifications: (Boolean) -> Unit,
    onCopyFeedback: () -> Unit = {}
) {
    val p = rememberChatPalette()
    val clipboardManager = LocalClipboardManager.current

    var actionMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var pendingDeleteMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var pendingReportMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var showDeleteConversationDialog by remember { mutableStateOf(false) }
    var showEditNameDialog by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(p.background)
            .statusBarsPadding()
            .imePadding()
            .testTag("chat_screen"),
        contentAlignment = Alignment.TopCenter
    ) {
        if (!uiState.hasEnteredChat) {
            ChatEntryView(
                initialName = uiState.displayName,
                isLoading = uiState.isLoading,
                errorMessage = uiState.errorMessage,
                palette = p,
                onNavigateBack = onNavigateBack,
                onEnterChat = onEnterChat
            )
        } else {
            val activeMessages = if (uiState.activeSection == ChatSection.PUBLIC) {
                uiState.publicMessages
            } else {
                uiState.privateMessages
            }
            val pinnedPublic = remember(uiState.publicMessages) {
                uiState.publicMessages.filter { it.isPinned && !it.isDeleted }
            }
            val listState = rememberLazyListState()
            var composerText by remember { mutableStateOf("") }

            LaunchedEffect(uiState.editingMessage?.id) {
                val editing = uiState.editingMessage
                if (editing != null) {
                    composerText = editing.content
                }
            }

            LaunchedEffect(activeMessages.size, uiState.activeSection) {
                if (activeMessages.isNotEmpty()) {
                    listState.animateScrollToItem(activeMessages.lastIndex)
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 760.dp)
            ) {
                // Top Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        IconButton(
                            onClick = onNavigateBack,
                            modifier = Modifier.testTag("chat_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Back",
                                tint = p.textPrimary
                            )
                        }
                        Column {
                            Text(
                                text = "CTECS Chat",
                                color = p.textPrimary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(p.success)
                                )
                                Text(
                                    text = "${uiState.displayName} • ${uiState.onlineUsersCount} active",
                                    color = p.textMuted,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { showEditNameDialog = true },
                            modifier = Modifier.testTag("chat_edit_name_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Edit,
                                contentDescription = "Edit display name",
                                tint = p.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(
                            onClick = { onToggleNotifications(!uiState.notificationsEnabled) },
                            modifier = Modifier.testTag("chat_notifications_toggle")
                        ) {
                            Icon(
                                imageVector = if (uiState.notificationsEnabled) {
                                    Icons.Rounded.NotificationsActive
                                } else {
                                    Icons.Rounded.NotificationsOff
                                },
                                contentDescription = if (uiState.notificationsEnabled) {
                                    "Disable chat notifications"
                                } else {
                                    "Enable chat notifications"
                                },
                                tint = if (uiState.notificationsEnabled) p.accent else p.textMuted,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        if (uiState.activeSection == ChatSection.PRIVATE && uiState.privateMessages.isNotEmpty()) {
                            IconButton(
                                onClick = { showDeleteConversationDialog = true },
                                modifier = Modifier.testTag("chat_delete_private_conversation_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteSweep,
                                    contentDescription = "Delete private conversation",
                                    tint = p.error,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                        IconButton(
                            onClick = onRefresh,
                            modifier = Modifier.testTag("chat_refresh_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "Refresh chat",
                                tint = p.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                // Public / Private Minimalist Borderless Section Switcher
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(p.surface)
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ChatSection.entries.forEach { section ->
                        val selected = uiState.activeSection == section
                        val badgeCount = if (section == ChatSection.PRIVATE) uiState.unreadPrivateCount else 0
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 40.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(if (selected) p.accent.copy(alpha = 0.18f) else Color.Transparent)
                                .clickable { onSelectSection(section) }
                                .testTag("chat_tab_${section.key}"),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = section.label,
                                    color = if (selected) p.accent else p.textSecondary,
                                    fontSize = 12.5.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                                )
                                if (badgeCount > 0) {
                                    Surface(
                                        shape = CircleShape,
                                        color = p.error
                                    ) {
                                        Text(
                                            text = if (badgeCount > 99) "99+" else badgeCount.toString(),
                                            color = Color.White,
                                            fontSize = 9.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Status / Error Strip
                if (!uiState.errorMessage.isNullOrBlank()) {
                    Text(
                        text = uiState.errorMessage,
                        color = p.error,
                        fontSize = 11.5.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(p.error.copy(alpha = 0.12f))
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                            .testTag("chat_error_banner")
                    )
                } else if (!uiState.statusNotice.isNullOrBlank()) {
                    Text(
                        text = uiState.statusNotice,
                        color = p.accent,
                        fontSize = 11.5.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(p.accent.copy(alpha = 0.10f))
                            .padding(horizontal = 14.dp, vertical = 5.dp)
                    )
                }

                // Pinned Announcements Strip (Public Chat) or Private Thread Banner (Private Chat)
                if (uiState.activeSection == ChatSection.PUBLIC && pinnedPublic.isNotEmpty()) {
                    val latestPinned = pinnedPublic.last()
                    Surface(
                        color = p.pinnedBg,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 4.dp)
                            .testTag("chat_pinned_banner")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PushPin,
                                contentDescription = "Pinned announcement",
                                tint = p.warning,
                                modifier = Modifier.size(14.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Pinned • ${latestPinned.senderName}" +
                                        if (pinnedPublic.size > 1) " (+${pinnedPublic.size - 1} more)" else "",
                                    color = p.warning,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = latestPinned.content,
                                    color = p.textPrimary,
                                    fontSize = 12.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                } else if (uiState.activeSection == ChatSection.PRIVATE) {
                    val conv = uiState.privateConversation
                    Surface(
                        color = p.surface,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 4.dp)
                            .testTag("chat_private_header_banner")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Lock,
                                    contentDescription = "Private conversation",
                                    tint = p.adminAccent,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "Private 1:1 with CTECS Admin • Auto-deletes after 48h",
                                    color = p.textSecondary,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (conv != null) {
                                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    if (conv.isPinned) {
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = p.warning.copy(alpha = 0.18f)
                                        ) {
                                            Text(
                                                text = "PINNED",
                                                color = p.warning,
                                                fontSize = 9.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = p.accent.copy(alpha = 0.14f)
                                    ) {
                                        Text(
                                            text = conv.status.replace('_', ' ').uppercase(Locale.US),
                                            color = p.accent,
                                            fontSize = 9.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Messages List
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    if (uiState.isLoading && activeMessages.isEmpty()) {
                        CircularProgressIndicator(
                            color = p.accent,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.align(Alignment.Center)
                        )
                    } else if (activeMessages.isEmpty()) {
                        Column(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(horizontal = 28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Chat,
                                contentDescription = null,
                                tint = p.textMuted,
                                modifier = Modifier.size(30.dp)
                            )
                            Text(
                                text = if (uiState.activeSection == ChatSection.PUBLIC) {
                                    "No public messages yet"
                                } else {
                                    "Start a private conversation with Admin"
                                },
                                color = p.textSecondary,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "Unpinned messages are automatically deleted after 48 hours.",
                                color = p.textMuted,
                                fontSize = 11.5.sp
                            )
                        }
                    } else {
                        val isConvPinned = uiState.activeSection == ChatSection.PRIVATE &&
                            (uiState.privateConversation?.isPinned == true)
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("chat_messages_list"),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(
                                items = activeMessages,
                                key = { it.id }
                            ) { msg ->
                                val isOwn = !msg.isAdmin &&
                                    msg.senderInstallationId == uiState.installationId
                                ChatMessageBubble(
                                    message = msg,
                                    isOwnMessage = isOwn,
                                    isConversationPinned = isConvPinned,
                                    palette = p,
                                    onClick = { actionMessage = msg }
                                )
                            }
                        }
                    }
                }

                // Reply / Edit Context Bar
                val activeReply = uiState.replyingTo
                val activeEdit = uiState.editingMessage
                if (activeReply != null || activeEdit != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(p.surface)
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (activeEdit != null) {
                                    "Editing message"
                                } else {
                                    "Replying to ${activeReply?.senderName}"
                                },
                                color = p.accent,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = (activeEdit ?: activeReply)?.content.orEmpty(),
                                color = p.textSecondary,
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(
                            onClick = {
                                if (activeEdit != null) composerText = ""
                                onCancelReplyOrEdit()
                            },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Cancel",
                                tint = p.textMuted,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }

                // Pending Attachment Bar
                val pendingAtt = uiState.pendingAttachment
                if (pendingAtt != null && activeEdit == null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(p.surfaceElevated)
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Attached: ${pendingAtt.fileName} (${pendingAtt.sizeBytes / 1024} KB)",
                            color = p.textPrimary,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = onClearPendingAttachment,
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Remove attachment",
                                tint = p.textMuted,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }

                HorizontalDivider(color = p.divider)

                // Simple Input Bar with Send Button
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(p.background)
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (activeEdit == null) {
                        IconButton(
                            onClick = onAttachImageClick,
                            modifier = Modifier.testTag("chat_attach_image_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AddPhotoAlternate,
                                contentDescription = "Attach image",
                                tint = p.textSecondary,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                    }
                    OutlinedTextField(
                        value = composerText,
                        onValueChange = { if (it.length <= 2000) composerText = it },
                        placeholder = {
                            Text(
                                text = if (activeEdit != null) {
                                    "Edit message..."
                                } else if (uiState.activeSection == ChatSection.PUBLIC) {
                                    "Message everyone in CTECS..."
                                } else {
                                    "Message CTECS Admin privately..."
                                },
                                color = p.textMuted,
                                fontSize = 13.sp
                            )
                        },
                        maxLines = 4,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Color.Transparent,
                            unfocusedBorderColor = Color.Transparent,
                            focusedContainerColor = p.surface,
                            unfocusedContainerColor = p.surface,
                            focusedTextColor = p.textPrimary,
                            unfocusedTextColor = p.textPrimary
                        ),
                        shape = RoundedCornerShape(22.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("chat_message_input")
                    )

                    val canSend = composerText.trim().isNotEmpty() ||
                        (uiState.pendingAttachment != null && activeEdit == null)
                    Surface(
                        shape = CircleShape,
                        color = if (canSend) p.accent else p.surfaceElevated,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .clickable(enabled = canSend && !uiState.isSending) {
                                val textToSend = composerText.trim()
                                composerText = ""
                                if (activeEdit != null) {
                                    onSubmitEdit(textToSend)
                                } else {
                                    onSendMessage(textToSend)
                                }
                            }
                            .testTag("chat_send_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (uiState.isSending) {
                                CircularProgressIndicator(
                                    color = Color.White,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp)
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.Send,
                                    contentDescription = "Send",
                                    tint = if (canSend) Color.White else p.textMuted,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Message Action Dialog
    actionMessage?.let { msg ->
        val isOwn = !msg.isAdmin && msg.senderInstallationId == uiState.installationId
        ChatMessageActionDialog(
            message = msg,
            isOwnMessage = isOwn,
            palette = p,
            onDismiss = { actionMessage = null },
            onReply = {
                actionMessage = null
                onStartReply(msg)
            },
            onCopy = {
                clipboardManager.setText(AnnotatedString(msg.content))
                actionMessage = null
                onCopyFeedback()
            },
            onEdit = {
                actionMessage = null
                onStartEdit(msg)
            },
            onDelete = {
                actionMessage = null
                pendingDeleteMessage = msg
            },
            onReport = {
                actionMessage = null
                pendingReportMessage = msg
            }
        )
    }

    // Confirm Permanent Single-Message Deletion
    pendingDeleteMessage?.let { msg ->
        ChatConfirmDeleteDialog(
            title = "Delete Message Permanently?",
            message = "This will permanently remove your message for everyone. This cannot be undone.",
            palette = p,
            onDismiss = { pendingDeleteMessage = null },
            onConfirm = {
                val target = msg
                pendingDeleteMessage = null
                onDeleteOwnMessage(target)
            }
        )
    }

    // Confirm Permanent Own Private Conversation Deletion
    if (showDeleteConversationDialog) {
        ChatConfirmDeleteDialog(
            title = "Delete Private Conversation?",
            message = "This permanently deletes your private chat history with Admin unless Admin has pinned the conversation.",
            confirmLabel = "Delete Chat",
            palette = p,
            onDismiss = { showDeleteConversationDialog = false },
            onConfirm = {
                showDeleteConversationDialog = false
                onDeleteOwnConversation()
            }
        )
    }

    // Report Message Dialog
    pendingReportMessage?.let { msg ->
        ChatReportDialog(
            palette = p,
            onDismiss = { pendingReportMessage = null },
            onSubmit = { reason ->
                val target = msg
                pendingReportMessage = null
                onReportMessage(target, reason)
            }
        )
    }

    // Edit Display Name Dialog
    if (showEditNameDialog) {
        ChatEditNameDialog(
            currentName = uiState.displayName,
            palette = p,
            onDismiss = { showEditNameDialog = false },
            onSave = { newName ->
                showEditNameDialog = false
                onEnterChat(newName)
            }
        )
    }
}

@Composable
private fun ChatEntryView(
    initialName: String,
    isLoading: Boolean,
    errorMessage: String?,
    palette: ChatPalette,
    onNavigateBack: () -> Unit,
    onEnterChat: (String) -> Unit
) {
    var nameInput by remember(initialName) { mutableStateOf(initialName) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 520.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag("chat_entry_screen")
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = onNavigateBack,
                modifier = Modifier.testTag("chat_entry_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    tint = palette.textPrimary
                )
            }
            Text(
                text = "CTECS Chat",
                color = palette.textPrimary,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        Spacer(modifier = Modifier.weight(0.3f))

        Surface(
            shape = RoundedCornerShape(20.dp),
            color = palette.surface,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Surface(
                    shape = CircleShape,
                    color = palette.accent.copy(alpha = 0.16f),
                    modifier = Modifier.size(54.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Chat,
                            contentDescription = "CTECS Chat",
                            tint = palette.accent,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }

                Text(
                    text = "Join CTECS Chat",
                    color = palette.textPrimary,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold
                )

                Text(
                    text = "Enter your display name to access Public Chat with all CTECS users and Private Chat with Admin. No signup needed.",
                    color = palette.textSecondary,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp
                )

                OutlinedTextField(
                    value = nameInput,
                    onValueChange = { if (it.length <= 40) nameInput = it },
                    placeholder = { Text("Enter your display name", color = palette.textMuted) },
                    singleLine = true,
                    enabled = !isLoading,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (nameInput.trim().length >= 2 && !isLoading) {
                                onEnterChat(nameInput.trim())
                            }
                        }
                    ),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = palette.accent,
                        unfocusedBorderColor = palette.divider,
                        focusedContainerColor = palette.surfaceElevated,
                        unfocusedContainerColor = palette.surfaceElevated,
                        focusedTextColor = palette.textPrimary,
                        unfocusedTextColor = palette.textPrimary
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("chat_display_name_input")
                )

                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage,
                        color = palette.error,
                        fontSize = 12.sp,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Button(
                    onClick = { onEnterChat(nameInput.trim()) },
                    enabled = nameInput.trim().length >= 2 && !isLoading,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.accent,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("chat_enter_button")
                ) {
                    if (isLoading) {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Entering...", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    } else {
                        Text("Enter Chat", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                Text(
                    text = "Unpinned messages are automatically removed after 48 hours.",
                    color = palette.textMuted,
                    fontSize = 11.sp
                )
            }
        }

        Spacer(modifier = Modifier.weight(0.7f))
    }
}
