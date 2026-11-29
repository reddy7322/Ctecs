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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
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
import androidx.compose.material3.TextButton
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
import com.example.chat.AdminChatFilter
import com.example.chat.AdminChatUiState
import com.example.chat.ChatAttachment
import com.example.chat.ChatMessage
import com.example.chat.ChatNameValidator
import com.example.chat.ChatNavTab
import com.example.chat.ChatPrivateConversation
import com.example.chat.UserChatUiState
import com.example.ui.MainViewModel
import com.example.ui.admin.AdminPasscodeDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ChatScreen(
    viewModel: MainViewModel,
    onNavigateBack: () -> Unit
) {
    val uiState by viewModel.userChatUiState.collectAsStateWithLifecycle()
    val adminChatState by viewModel.adminChatUiState.collectAsStateWithLifecycle()
    val adminSession by viewModel.adminSession.collectAsStateWithLifecycle()
    val adminDashboardState by viewModel.adminDashboardUiState.collectAsStateWithLifecycle()
    val isAdminMode = adminSession != null

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showAdminLoginDialog by remember { mutableStateOf(false) }

    val handleBack: () -> Unit = {
        when {
            isAdminMode && adminChatState.selectedConversation != null -> viewModel.closeAdminPrivateConversation()
            uiState.activeNavTab != ChatNavTab.CHATS -> viewModel.setChatNavTab(ChatNavTab.CHATS)
            else -> onNavigateBack()
        }
    }
    BackHandler { handleBack() }

    // Live polling synced dynamically for User Mode or Admin Mode (zero restart needed)
    LaunchedEffect(uiState.hasEnteredChat, isAdminMode, uiState.activeNavTab, adminChatState.selectedConversation?.id) {
        if (isAdminMode) {
            viewModel.refreshAdminChatUnified(silent = false)
            while (true) {
                delay(4000L)
                viewModel.refreshAdminChatUnified(silent = true)
            }
        } else if (uiState.hasEnteredChat) {
            viewModel.refreshCurrentChat(silent = false)
            while (true) {
                delay(4000L)
                viewModel.refreshCurrentChat(silent = true)
            }
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val encoded = withContext(Dispatchers.IO) { encodeImageUriToPendingAttachment(context, uri) }
                if (encoded != null) {
                    if (isAdminMode) viewModel.setAdminPendingAttachment(encoded)
                    else viewModel.setChatPendingAttachment(encoded)
                } else {
                    viewModel.showToast("Could not attach photo (max 1 MB)")
                }
            }
        }
    }

    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val encoded = withContext(Dispatchers.IO) { encodeDocumentUriToPendingAttachment(context, uri) }
                if (encoded != null) {
                    if (isAdminMode) viewModel.setAdminPendingAttachment(encoded)
                    else viewModel.setChatPendingAttachment(encoded)
                } else {
                    viewModel.showToast("Supported: PDF, TXT, KML, KMZ, ZIP, Images (max 1.5 MB)")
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
        adminChatState = adminChatState,
        isAdminMode = isAdminMode,
        onNavigateBack = handleBack,
        onEnterChat = { viewModel.enterChat(it) },
        onRequestAdminLogin = {
            viewModel.clearAdminAuthError()
            showAdminLoginDialog = true
        },
        onAdminLogout = {
            viewModel.logoutAdmin()
            viewModel.showToast("Admin Mode off")
        },
        onSelectNavTab = { viewModel.setChatNavTab(it) },
        onSearchChanged = { viewModel.setChatSearchQuery(it) },
        onOpenAdminConversation = { viewModel.openAdminPrivateConversation(it) },
        onSelectAdminFilter = { viewModel.setAdminChatFilter(it) },
        onSendMessage = { content, asAnnouncement, asPinned ->
            if (isAdminMode) {
                if (uiState.activeNavTab == ChatNavTab.PUBLIC) {
                    viewModel.adminSendPublicAnnouncement(content, asAnnouncement, asPinned)
                } else {
                    viewModel.adminSendPrivateReply(content)
                }
            } else {
                viewModel.sendChatMessage(content)
            }
        },
        onSubmitEdit = { newText ->
            if (isAdminMode) viewModel.adminSubmitEditChatMessage(newText)
            else viewModel.submitEditChatMessage(newText)
        },
        onStartReply = { msg ->
            if (isAdminMode) viewModel.setAdminChatReplyTo(msg)
            else viewModel.setChatReplyTo(msg)
        },
        onStartEdit = { msg ->
            if (isAdminMode) viewModel.startAdminEditChatMessage(msg)
            else viewModel.startEditChatMessage(msg)
        },
        onCancelReplyOrEdit = {
            if (isAdminMode) viewModel.cancelAdminReplyOrEdit()
            else viewModel.cancelChatReplyOrEdit()
        },
        onTogglePinMessage = { msg ->
            if (isAdminMode) {
                viewModel.adminTogglePinChatMessage(msg.scope, msg.id, !msg.isPinned)
            } else {
                viewModel.togglePinOwnPrivateMessage(msg)
            }
        },
        onDeleteMessage = { msg ->
            if (isAdminMode) viewModel.adminDeleteChatMessage(msg.scope, msg.id)
            else viewModel.deleteOwnChatMessage(msg)
        },
        onForwardToPublic = { msg -> viewModel.forwardChatMessageToPublic(msg, isAdminMode) },
        onForwardToUserPrivate = { msg -> viewModel.forwardChatMessageToPrivate(msg, null, false) },
        onForwardToAdminConversation = { msg, conv -> viewModel.forwardChatMessageToPrivate(msg, conv.id, true) },
        onDeleteOwnConversation = { viewModel.deleteOwnPrivateConversation() },
        onReportMessage = { msg, reason -> viewModel.reportChatMessage(msg, reason) },
        onAttachImageClick = {
            photoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        },
        onAttachDocumentClick = {
            documentPickerLauncher.launch(
                arrayOf(
                    "application/pdf",
                    "text/plain",
                    "application/zip",
                    "application/vnd.google-earth.kml+xml",
                    "application/vnd.google-earth.kmz",
                    "application/octet-stream",
                    "image/*"
                )
            )
        },
        onClearPendingAttachment = {
            if (isAdminMode) viewModel.setAdminPendingAttachment(null)
            else viewModel.setChatPendingAttachment(null)
        },
        onTypingChanged = { isTyping -> viewModel.sendChatTyping(isTyping, isAdminMode) },
        onToggleNotifications = { wantEnable ->
            if (wantEnable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                viewModel.toggleChatNotifications(wantEnable)
            }
        },
        onAdminUpdateConversation = { id, pin, status -> viewModel.adminUpdatePrivateConversation(id, pin, status) },
        onAdminDeleteConversation = { id -> viewModel.adminDeletePrivateConversation(id) },
        onAdminClearUnpinned = { viewModel.adminClearEligibleChats("all") },
        onAdminOpenReports = { viewModel.refreshAdminReports() },
        onAdminResolveReport = { id, st, del, mute -> viewModel.adminResolveChatReport(id, st, del, mute) },
        onDownloadAttachment = { att ->
            val ok = downloadChatAttachment(context, att)
            viewModel.showToast(if (ok) "Downloading ${att.fileName}" else "Unable to download")
        },
        onCopyFeedback = { viewModel.showToast("Copied") }
    )

    if (showAdminLoginDialog && !isAdminMode) {
        AdminPasscodeDialog(
            isLoading = adminDashboardState.isAuthenticating,
            errorMessage = adminDashboardState.authError,
            sessionNotice = adminDashboardState.sessionNotice,
            onDismiss = {
                viewModel.clearAdminAuthError()
                showAdminLoginDialog = false
            },
            onSubmitPasscode = { passcode ->
                viewModel.loginAdmin(passcode) {
                    showAdminLoginDialog = false
                    viewModel.showToast("Admin Mode active")
                }
            }
        )
    }
}

@Composable
fun ChatScreenContent(
    uiState: UserChatUiState,
    adminChatState: AdminChatUiState = AdminChatUiState(),
    isAdminMode: Boolean = false,
    onNavigateBack: () -> Unit,
    onEnterChat: (String) -> Unit,
    onRequestAdminLogin: () -> Unit = {},
    onAdminLogout: () -> Unit = {},
    onSelectNavTab: (ChatNavTab) -> Unit = {},
    onSearchChanged: (String) -> Unit = {},
    onOpenAdminConversation: (ChatPrivateConversation) -> Unit = {},
    onSelectAdminFilter: (AdminChatFilter) -> Unit = {},
    onSendMessage: (content: String, asAnnouncement: Boolean, asPinned: Boolean) -> Unit = { _, _, _ -> },
    onSubmitEdit: (String) -> Unit = {},
    onStartReply: (ChatMessage) -> Unit = {},
    onStartEdit: (ChatMessage) -> Unit = {},
    onCancelReplyOrEdit: () -> Unit = {},
    onTogglePinMessage: (ChatMessage) -> Unit = {},
    onDeleteMessage: (ChatMessage) -> Unit = {},
    onForwardToPublic: (ChatMessage) -> Unit = {},
    onForwardToUserPrivate: (ChatMessage) -> Unit = {},
    onForwardToAdminConversation: (ChatMessage, ChatPrivateConversation) -> Unit = { _, _ -> },
    onDeleteOwnConversation: () -> Unit = {},
    onReportMessage: (ChatMessage, String) -> Unit = { _, _ -> },
    onAttachImageClick: () -> Unit = {},
    onAttachDocumentClick: () -> Unit = {},
    onClearPendingAttachment: () -> Unit = {},
    onTypingChanged: (Boolean) -> Unit = {},
    onToggleNotifications: (Boolean) -> Unit = {},
    onAdminUpdateConversation: (String, Boolean?, String?) -> Unit = { _, _, _ -> },
    onAdminDeleteConversation: (String) -> Unit = {},
    onAdminClearUnpinned: () -> Unit = {},
    onAdminOpenReports: () -> Unit = {},
    onAdminResolveReport: (String, String, Boolean, Boolean) -> Unit = { _, _, _, _ -> },
    onDownloadAttachment: (ChatAttachment) -> Unit = {},
    onCopyFeedback: () -> Unit = {}
) {
    val p = rememberChatPalette()
    val clipboardManager = LocalClipboardManager.current

    var showSearch by remember { mutableStateOf(false) }
    var actionMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var forwardingMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var pendingDeleteMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var pendingReportMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var previewAttachment by remember { mutableStateOf<ChatAttachment?>(null) }
    var showDeleteOwnConvDialog by remember { mutableStateOf(false) }
    var pendingDeleteAdminConv by remember { mutableStateOf<ChatPrivateConversation?>(null) }
    var showClearUnpinnedConfirm by remember { mutableStateOf(false) }
    var showReportsDialog by remember { mutableStateOf(false) }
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
        if (!uiState.hasEnteredChat && !isAdminMode) {
            ChatEntryView(
                initialName = uiState.displayName,
                isLoading = uiState.isLoading,
                errorMessage = uiState.errorMessage,
                palette = p,
                onNavigateBack = onNavigateBack,
                onEnterChat = onEnterChat,
                onRequestAdminLogin = onRequestAdminLogin
            )
        } else {
            val isInAdminPrivateThread = isAdminMode && adminChatState.selectedConversation != null
            val isInPublicThread = uiState.activeNavTab == ChatNavTab.PUBLIC && !isInAdminPrivateThread
            val isInUserPrivateThread = !isAdminMode && uiState.activeNavTab == ChatNavTab.PRIVATE
            val isShowingThread = isInPublicThread || isInUserPrivateThread || isInAdminPrivateThread

            val activeTypingUsers = when {
                isInAdminPrivateThread -> adminChatState.selectedConversationTypingUsers
                isInPublicThread -> if (isAdminMode) adminChatState.publicTypingUsers else uiState.publicTypingUsers
                isInUserPrivateThread -> uiState.privateTypingUsers
                else -> emptyList()
            }
            val typingLine = formatTypingSummary(activeTypingUsers)
            val realActiveCount = if (isAdminMode) adminChatState.overview.onlineUsers else uiState.onlineUsersCount

            val topTitle = when {
                isInAdminPrivateThread -> adminChatState.selectedConversation?.userDisplayName ?: "Private"
                isInPublicThread -> "Public"
                isInUserPrivateThread -> "Admin"
                uiState.activeNavTab == ChatNavTab.PRIVATE -> "Private"
                else -> "Chats"
            }
            val topSubtitle = when {
                !typingLine.isNullOrBlank() -> typingLine
                isInPublicThread && realActiveCount > 0 -> "$realActiveCount active"
                else -> null
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 760.dp)
            ) {
                // Minimal Top App Bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 4.dp),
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
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = topTitle,
                                    color = p.textPrimary,
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (isAdminMode) {
                                    Text(
                                        text = "Admin",
                                        color = p.adminAccent,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(p.adminAccent.copy(alpha = 0.16f))
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                            .testTag("chat_admin_mode_badge")
                                    )
                                }
                            }
                            if (!topSubtitle.isNullOrBlank()) {
                                Text(
                                    text = topSubtitle,
                                    color = if (!typingLine.isNullOrBlank()) p.accent else p.textMuted,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("chat_top_subtitle")
                                )
                            }
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = {
                                showSearch = !showSearch
                                if (!showSearch) onSearchChanged("")
                            },
                            modifier = Modifier.testTag("chat_search_toggle")
                        ) {
                            Icon(
                                imageVector = if (showSearch) Icons.Rounded.Close else Icons.Rounded.Search,
                                contentDescription = "Search",
                                tint = p.textSecondary,
                                modifier = Modifier.size(19.dp)
                            )
                        }

                        if (isAdminMode) {
                            Box {
                                IconButton(
                                    onClick = {
                                        onAdminOpenReports()
                                        showReportsDialog = true
                                    },
                                    modifier = Modifier.testTag("chat_admin_reports_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Flag,
                                        contentDescription = "Reports",
                                        tint = if (adminChatState.overview.openReports > 0) p.warning else p.textSecondary,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                                if (adminChatState.overview.openReports > 0) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(top = 8.dp, end = 8.dp)
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(p.error)
                                    )
                                }
                            }
                            IconButton(
                                onClick = onAdminLogout,
                                modifier = Modifier.testTag("chat_admin_logout_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.Logout,
                                    contentDescription = "Exit Admin Mode",
                                    tint = p.adminAccent,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        } else {
                            if (isInUserPrivateThread && uiState.privateMessages.isNotEmpty()) {
                                IconButton(
                                    onClick = { showDeleteOwnConvDialog = true },
                                    modifier = Modifier.testTag("chat_delete_private_conversation_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteSweep,
                                        contentDescription = "Delete chat",
                                        tint = p.error,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }
                            IconButton(
                                onClick = { showEditNameDialog = true },
                                modifier = Modifier.testTag("chat_edit_name_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Edit,
                                    contentDescription = "Display name",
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
                                    contentDescription = "Notifications",
                                    tint = if (uiState.notificationsEnabled) p.accent else p.textMuted,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(
                                onClick = onRequestAdminLogin,
                                modifier = Modifier.testTag("chat_admin_toggle_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Shield,
                                    contentDescription = "Admin Login",
                                    tint = p.textMuted,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                    }
                }

                // Inline Search Bar (only when toggled)
                if (showSearch) {
                    OutlinedTextField(
                        value = uiState.searchQuery,
                        onValueChange = onSearchChanged,
                        placeholder = { Text("Search", color = p.textMuted, fontSize = 13.sp) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Color.Transparent,
                            unfocusedBorderColor = Color.Transparent,
                            focusedContainerColor = p.surface,
                            unfocusedContainerColor = p.surface,
                            focusedTextColor = p.textPrimary,
                            unfocusedTextColor = p.textPrimary
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                            .testTag("chat_search_input")
                    )
                }

                // Compact 3-Tab Navigation (Chats | Public | Private) — no nested submenus
                if (!isInAdminPrivateThread) {
                    val privateBadge = if (isAdminMode) {
                        adminChatState.overview.unreadPrivateMessages
                    } else {
                        uiState.unreadPrivateCount
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        ChatNavTab.entries.forEach { tab ->
                            val selected = uiState.activeNavTab == tab
                            val badge = if (tab == ChatNavTab.PRIVATE) privateBadge else 0
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 40.dp)
                                    .clickable { onSelectNavTab(tab) }
                                    .testTag("chat_nav_${tab.key}"),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    modifier = Modifier.padding(vertical = 8.dp)
                                ) {
                                    Text(
                                        text = tab.label,
                                        color = if (selected) p.accent else p.textMuted,
                                        fontSize = 13.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                                    )
                                    if (badge > 0) {
                                        Surface(shape = CircleShape, color = p.accent) {
                                            Text(
                                                text = if (badge > 99) "99+" else badge.toString(),
                                                color = Color.White,
                                                fontSize = 9.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                            )
                                        }
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(0.55f)
                                        .height(2.dp)
                                        .background(if (selected) p.accent else Color.Transparent, CircleShape)
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = p.divider, thickness = 0.5.dp)

                // Slim Error Strip (only on error)
                val activeError = if (isAdminMode) adminChatState.errorMessage else uiState.errorMessage
                if (!activeError.isNullOrBlank()) {
                    Text(
                        text = activeError,
                        color = p.error,
                        fontSize = 11.5.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(p.error.copy(alpha = 0.10f))
                            .padding(horizontal = 14.dp, vertical = 5.dp)
                            .testTag("chat_error_banner")
                    )
                }

                // Body: Conversation List OR Active Thread
                if (!isShowingThread) {
                    ChatConversationListView(
                        isAdminMode = isAdminMode,
                        showPublicEntry = uiState.activeNavTab == ChatNavTab.CHATS,
                        searchQuery = uiState.searchQuery,
                        publicMessages = if (isAdminMode) adminChatState.publicMessages else uiState.publicMessages,
                        userPrivateConversation = uiState.privateConversation,
                        userUnreadPrivateCount = uiState.unreadPrivateCount,
                        adminConversations = adminChatState.privateConversations,
                        adminFilter = adminChatState.filter,
                        palette = p,
                        onOpenPublic = { onSelectNavTab(ChatNavTab.PUBLIC) },
                        onOpenUserPrivate = { onSelectNavTab(ChatNavTab.PRIVATE) },
                        onOpenAdminConversation = onOpenAdminConversation,
                        onSelectAdminFilter = onSelectAdminFilter,
                        onRequestClearUnpinned = { showClearUnpinnedConfirm = true }
                    )
                } else {
                    val threadMessages = when {
                        isInAdminPrivateThread -> adminChatState.selectedConversationMessages
                        isInPublicThread -> if (isAdminMode) adminChatState.publicMessages else uiState.publicMessages
                        else -> uiState.privateMessages
                    }
                    val activeConv = if (isInAdminPrivateThread) {
                        adminChatState.selectedConversation
                    } else {
                        uiState.privateConversation
                    }

                    ChatThreadView(
                        isPublicRoom = isInPublicThread,
                        isAdminMode = isAdminMode,
                        userInstallationId = uiState.installationId,
                        messages = threadMessages,
                        searchQuery = uiState.searchQuery,
                        typingUsers = activeTypingUsers,
                        privateConversation = activeConv,
                        isLoading = if (isAdminMode) adminChatState.isLoading else uiState.isLoading,
                        isSending = if (isAdminMode) adminChatState.isSubmitting else uiState.isSending,
                        replyingTo = if (isAdminMode) adminChatState.replyingTo else uiState.replyingTo,
                        editingMessage = if (isAdminMode) adminChatState.editingMessage else uiState.editingMessage,
                        pendingAttachment = if (isAdminMode) adminChatState.pendingAttachment else uiState.pendingAttachment,
                        palette = p,
                        onMessageClick = { actionMessage = it },
                        onAttachmentClick = { att ->
                            if (att.mimeType.startsWith("image/") && !att.signedUrl.isNullOrBlank()) {
                                previewAttachment = att
                            } else {
                                onDownloadAttachment(att)
                            }
                        },
                        onSendMessage = onSendMessage,
                        onSubmitEdit = onSubmitEdit,
                        onCancelReplyOrEdit = onCancelReplyOrEdit,
                        onClearPendingAttachment = onClearPendingAttachment,
                        onAttachImageClick = onAttachImageClick,
                        onAttachDocumentClick = onAttachDocumentClick,
                        onTypingChanged = onTypingChanged,
                        onAdminTogglePinConversation = {
                            activeConv?.let { onAdminUpdateConversation(it.id, !it.isPinned, null) }
                        },
                        onAdminChangeStatus = { newStatus ->
                            activeConv?.let { onAdminUpdateConversation(it.id, null, newStatus) }
                        },
                        onAdminRequestDeleteConversation = {
                            activeConv?.let { pendingDeleteAdminConv = it }
                        }
                    )
                }
            }
        }
    }

    // Message Action Dialog (Dynamic permissions: User vs Admin Mode)
    actionMessage?.let { msg ->
        val isOwn = if (isAdminMode) msg.isAdmin else (!msg.isAdmin && msg.senderInstallationId == uiState.installationId)
        val canPin = isAdminMode || (!isAdminMode && msg.scope == "private")
        ChatMessageActionDialog(
            message = msg,
            isOwnMessage = isOwn,
            isAdminMode = isAdminMode,
            canPinMessage = canPin,
            palette = p,
            onDismiss = { actionMessage = null },
            onReply = {
                actionMessage = null
                onStartReply(msg)
            },
            onForward = {
                actionMessage = null
                forwardingMessage = msg
            },
            onCopy = {
                clipboardManager.setText(AnnotatedString(msg.content))
                actionMessage = null
                onCopyFeedback()
            },
            onTogglePin = {
                actionMessage = null
                onTogglePinMessage(msg)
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

    // Forward Message Picker
    forwardingMessage?.let { msg ->
        ChatForwardDialog(
            isAdminMode = isAdminMode,
            adminConversations = adminChatState.privateConversations,
            palette = p,
            onDismiss = { forwardingMessage = null },
            onForwardToPublic = {
                forwardingMessage = null
                onForwardToPublic(msg)
            },
            onForwardToUserPrivate = {
                forwardingMessage = null
                onForwardToUserPrivate(msg)
            },
            onForwardToAdminConversation = { conv ->
                forwardingMessage = null
                onForwardToAdminConversation(msg, conv)
            }
        )
    }

    // Image Preview + Download Dialog
    previewAttachment?.let { att ->
        ChatAttachmentPreviewDialog(
            attachment = att,
            palette = p,
            onDismiss = { previewAttachment = null },
            onDownload = { onDownloadAttachment(att) }
        )
    }

    // Confirm Single-Message Deletion
    pendingDeleteMessage?.let { msg ->
        ChatConfirmDeleteDialog(
            title = "Delete Message?",
            message = "This permanently removes the message.",
            palette = p,
            onDismiss = { pendingDeleteMessage = null },
            onConfirm = {
                val target = msg
                pendingDeleteMessage = null
                onDeleteMessage(target)
            }
        )
    }

    // Confirm User Own Private Conversation Deletion
    if (showDeleteOwnConvDialog) {
        ChatConfirmDeleteDialog(
            title = "Delete Chat?",
            message = "Permanently deletes your unpinned private chat with Admin.",
            palette = p,
            onDismiss = { showDeleteOwnConvDialog = false },
            onConfirm = {
                showDeleteOwnConvDialog = false
                onDeleteOwnConversation()
            }
        )
    }

    // Confirm Admin Conversation Deletion (including Pinned Conversations)
    pendingDeleteAdminConv?.let { conv ->
        ChatConfirmDeleteDialog(
            title = if (conv.isPinned) "Delete Pinned Chat?" else "Delete Chat?",
            message = if (conv.isPinned) {
                "Permanently deletes ${conv.userDisplayName}'s pinned conversation and all messages."
            } else {
                "Permanently deletes ${conv.userDisplayName}'s conversation."
            },
            palette = p,
            onDismiss = { pendingDeleteAdminConv = null },
            onConfirm = {
                val id = conv.id
                pendingDeleteAdminConv = null
                onAdminDeleteConversation(id)
            }
        )
    }

    // Confirm Admin Clear Eligible Unpinned Chats
    if (showClearUnpinnedConfirm) {
        ChatConfirmDeleteDialog(
            title = "Clear Unpinned Chats?",
            message = "Removes all unpinned messages and conversations. Pinned items are kept.",
            confirmLabel = "Clear",
            palette = p,
            onDismiss = { showClearUnpinnedConfirm = false },
            onConfirm = {
                showClearUnpinnedConfirm = false
                onAdminClearUnpinned()
            }
        )
    }

    // Admin Reports Modal
    if (showReportsDialog && isAdminMode) {
        ChatAdminReportsDialog(
            reports = adminChatState.reports,
            palette = p,
            onDismiss = { showReportsDialog = false },
            onResolveReport = onAdminResolveReport
        )
    }

    // Report Dialog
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
    if (showEditNameDialog && !isAdminMode) {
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
    onEnterChat: (String) -> Unit,
    onRequestAdminLogin: () -> Unit
) {
    var nameInput by remember(initialName) { mutableStateOf(initialName) }
    val trimmed = nameInput.trim()
    val reservedError = if (trimmed.length >= 2 && ChatNameValidator.isReservedAdminDisplayName(trimmed)) {
        "Reserved for Admin"
    } else null
    val displayError = reservedError ?: errorMessage

    Column(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 460.dp)
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .testTag("chat_entry_screen")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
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
            TextButton(
                onClick = onRequestAdminLogin,
                modifier = Modifier.testTag("chat_entry_admin_login_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Shield,
                    contentDescription = "Admin Login",
                    tint = palette.textMuted,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("Admin Login", color = palette.textMuted, fontSize = 12.sp)
            }
        }

        Spacer(modifier = Modifier.weight(0.32f))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(palette.accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Chat,
                    contentDescription = "Chat",
                    tint = palette.accent,
                    modifier = Modifier.size(26.dp)
                )
            }

            OutlinedTextField(
                value = nameInput,
                onValueChange = { if (it.length <= 40) nameInput = it },
                placeholder = { Text("Display name", color = palette.textMuted) },
                singleLine = true,
                enabled = !isLoading,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(
                    onDone = {
                        if (trimmed.length >= 2 && reservedError == null && !isLoading) {
                            onEnterChat(trimmed)
                        }
                    }
                ),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = palette.accent,
                    unfocusedBorderColor = Color.Transparent,
                    focusedContainerColor = palette.surface,
                    unfocusedContainerColor = palette.surface,
                    focusedTextColor = palette.textPrimary,
                    unfocusedTextColor = palette.textPrimary
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("chat_display_name_input")
            )

            if (!displayError.isNullOrBlank()) {
                Text(
                    text = displayError,
                    color = palette.error,
                    fontSize = 12.sp,
                    modifier = Modifier.testTag("chat_entry_error")
                )
            }

            Button(
                onClick = { onEnterChat(trimmed) },
                enabled = trimmed.length >= 2 && reservedError == null && !isLoading,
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
                } else {
                    Text("Enter Chat", fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        Spacer(modifier = Modifier.weight(0.68f))
    }
}
