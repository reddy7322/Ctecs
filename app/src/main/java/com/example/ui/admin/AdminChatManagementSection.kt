package com.example.ui.admin

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.chat.AdminChatFilter
import com.example.chat.AdminChatTab
import com.example.chat.AdminChatUiState
import com.example.chat.ChatMessage
import com.example.chat.ChatPrivateConversation
import com.example.chat.ChatReportItem
import com.example.chat.ChatRetentionFormatter
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AdminChatManagementSection(
    uiState: AdminChatUiState,
    palette: AdminPalette,
    onSelectTab: (AdminChatTab) -> Unit,
    onSelectFilter: (AdminChatFilter) -> Unit,
    onSearchChanged: (String) -> Unit,
    onOpenConversation: (ChatPrivateConversation) -> Unit,
    onCloseConversation: () -> Unit,
    onSendPrivateReply: (String) -> Unit,
    onSendPublicAnnouncement: (content: String, isAnnouncement: Boolean, isPinned: Boolean) -> Unit,
    onEditMessage: (scope: String, messageId: String, newContent: String) -> Unit,
    onDeleteMessage: (scope: String, messageId: String) -> Unit,
    onTogglePinMessage: (scope: String, messageId: String, isPinned: Boolean) -> Unit,
    onUpdateConversation: (conversationId: String, isPinned: Boolean?, status: String?) -> Unit,
    onDeleteConversation: (conversationId: String) -> Unit,
    onClearEligibleChats: (scope: String) -> Unit,
    onResolveReport: (reportId: String, status: String, deleteMessage: Boolean, muteSender: Boolean) -> Unit
) {
    var editingMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var deletingMessage by remember { mutableStateOf<ChatMessage?>(null) }
    var deletingConversation by remember { mutableStateOf<ChatPrivateConversation?>(null) }
    var showClearEligibleConfirm by remember { mutableStateOf<String?>(null) }

    val selectedConv = uiState.selectedConversation

    if (selectedConv != null) {
        AdminPrivateConversationDetailView(
            conversation = selectedConv,
            messages = uiState.selectedConversationMessages,
            isSubmitting = uiState.isSubmitting,
            palette = palette,
            onBack = onCloseConversation,
            onTogglePinConversation = {
                onUpdateConversation(selectedConv.id, !selectedConv.isPinned, null)
            },
            onChangeStatus = { newStatus ->
                onUpdateConversation(selectedConv.id, null, newStatus)
            },
            onRequestDeleteConversation = { deletingConversation = selectedConv },
            onSendReply = onSendPrivateReply,
            onEditMessage = { editingMessage = it },
            onDeleteMessage = { deletingMessage = it },
            onTogglePinMessage = { msg ->
                onTogglePinMessage("private", msg.id, !msg.isPinned)
            }
        )
    } else {
        var publicDraft by remember { mutableStateOf("") }
        var pinAnnouncement by remember { mutableStateOf(true) }
        var markAnnouncement by remember { mutableStateOf(true) }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("admin_chat_management_section"),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (!uiState.errorMessage.isNullOrBlank()) {
                item(key = "chat_err") {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = palette.error.copy(alpha = 0.14f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = uiState.errorMessage,
                            color = palette.error,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }
            if (!uiState.statusNotice.isNullOrBlank()) {
                item(key = "chat_notice") {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = palette.success.copy(alpha = 0.14f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = uiState.statusNotice,
                            color = palette.success,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }

            // Overview Metric Pills
            item(key = "chat_metrics") {
                val o = uiState.overview
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AdminChatStatPill("Unread", o.unreadPrivateMessages.toString(), palette.error, palette, Modifier.weight(1f))
                    AdminChatStatPill("Pinned", o.pinnedConversations.toString(), palette.warning, palette, Modifier.weight(1f))
                    AdminChatStatPill("Open", (o.openConversations + o.inProgressConversations).toString(), palette.accent, palette, Modifier.weight(1f))
                    AdminChatStatPill("Reports", o.openReports.toString(), palette.betaColor, palette, Modifier.weight(1f))
                }
            }

            // Sub-Tab Selector: Private | Public | Reports
            item(key = "chat_subtabs") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.card)
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    AdminChatTab.entries.forEach { tab ->
                        val selected = uiState.activeTab == tab
                        val countBadge = when (tab) {
                            AdminChatTab.PRIVATE -> uiState.overview.unreadPrivateMessages
                            AdminChatTab.REPORTS -> uiState.overview.openReports
                            AdminChatTab.PUBLIC -> 0
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 38.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(if (selected) palette.accent.copy(alpha = 0.18f) else Color.Transparent)
                                .clickable { onSelectTab(tab) }
                                .testTag("admin_chat_tab_${tab.key}"),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Text(
                                    text = tab.label,
                                    color = if (selected) palette.accent else palette.textSecondary,
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                                )
                                if (countBadge > 0) {
                                    Surface(shape = CircleShape, color = palette.error) {
                                        Text(
                                            text = countBadge.toString(),
                                            color = Color.White,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Search + Filter Row (for Private & Public tabs)
            if (uiState.activeTab != AdminChatTab.REPORTS) {
                item(key = "chat_search_filters") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = uiState.searchQuery,
                            onValueChange = onSearchChanged,
                            placeholder = {
                                Text(
                                    text = if (uiState.activeTab == AdminChatTab.PRIVATE) {
                                        "Search user name or message..."
                                    } else {
                                        "Search public chat messages..."
                                    },
                                    color = palette.textMuted,
                                    fontSize = 12.5.sp
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Search,
                                    contentDescription = "Search chat",
                                    tint = palette.textMuted,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            trailingIcon = {
                                if (uiState.searchQuery.isNotEmpty()) {
                                    IconButton(onClick = { onSearchChanged("") }) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "Clear",
                                            tint = palette.textMuted,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = palette.accent,
                                unfocusedBorderColor = palette.border,
                                focusedContainerColor = palette.card,
                                unfocusedContainerColor = palette.card,
                                focusedTextColor = palette.textPrimary,
                                unfocusedTextColor = palette.textPrimary
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("admin_chat_search_input")
                        )

                        if (uiState.activeTab == AdminChatTab.PRIVATE) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                AdminChatFilter.entries.forEach { filter ->
                                    val selected = uiState.filter == filter
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (selected) palette.accent.copy(alpha = 0.16f) else palette.card,
                                        border = BorderStroke(1.dp, if (selected) palette.accent else palette.border),
                                        modifier = Modifier
                                            .clickable { onSelectFilter(filter) }
                                            .testTag("admin_chat_filter_${filter.apiValue}")
                                    ) {
                                        Text(
                                            text = filter.label,
                                            color = if (selected) palette.accent else palette.textSecondary,
                                            fontSize = 11.5.sp,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (uiState.isLoading) {
                item(key = "loading") {
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = palette.accent, strokeWidth = 2.dp)
                    }
                }
            }

            when (uiState.activeTab) {
                AdminChatTab.PRIVATE -> {
                    item(key = "clear_eligible_private") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Private Conversations (${uiState.privateConversations.size})",
                                color = palette.textSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            TextButton(
                                onClick = { showClearEligibleConfirm = "private" },
                                modifier = Modifier.testTag("admin_clear_unpinned_private_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteSweep,
                                    contentDescription = "Clear unpinned private chats",
                                    tint = palette.error,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Clear Unpinned", color = palette.error, fontSize = 11.sp)
                            }
                        }
                    }

                    if (uiState.privateConversations.isEmpty() && !uiState.isLoading) {
                        item(key = "empty_priv") {
                            AdminEmptyBox("No matching private conversations.", palette)
                        }
                    } else {
                        items(uiState.privateConversations, key = { it.id }) { conv ->
                            AdminPrivateConversationCard(
                                conv = conv,
                                palette = palette,
                                onOpen = { onOpenConversation(conv) },
                                onTogglePin = { onUpdateConversation(conv.id, !conv.isPinned, null) },
                                onDelete = { deletingConversation = conv }
                            )
                        }
                    }
                }

                AdminChatTab.PUBLIC -> {
                    item(key = "public_announcement_box") {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = palette.card,
                            border = BorderStroke(1.dp, palette.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Campaign,
                                        contentDescription = "Announcement",
                                        tint = palette.accent,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "Post Public Admin Message / Announcement",
                                        color = palette.textPrimary,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                OutlinedTextField(
                                    value = publicDraft,
                                    onValueChange = { if (it.length <= 2000) publicDraft = it },
                                    placeholder = { Text("Write public announcement...", fontSize = 12.sp) },
                                    maxLines = 3,
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = palette.accent,
                                        unfocusedBorderColor = palette.border,
                                        focusedTextColor = palette.textPrimary,
                                        unfocusedTextColor = palette.textPrimary
                                    ),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("admin_public_message_input")
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Switch(checked = pinAnnouncement, onCheckedChange = { pinAnnouncement = it })
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Pin", color = palette.textSecondary, fontSize = 11.5.sp)
                                        }
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Switch(checked = markAnnouncement, onCheckedChange = { markAnnouncement = it })
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Notice", color = palette.textSecondary, fontSize = 11.5.sp)
                                        }
                                    }
                                    Button(
                                        onClick = {
                                            val text = publicDraft.trim()
                                            if (text.isNotEmpty()) {
                                                publicDraft = ""
                                                onSendPublicAnnouncement(text, markAnnouncement, pinAnnouncement)
                                            }
                                        },
                                        enabled = publicDraft.trim().isNotEmpty() && !uiState.isSubmitting,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = palette.accent,
                                            contentColor = Color.White
                                        ),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.testTag("admin_public_announcement_send")
                                    ) {
                                        Text("Post", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                    }

                    item(key = "clear_eligible_public") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Public Messages (${uiState.publicMessages.size})",
                                color = palette.textSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            TextButton(
                                onClick = { showClearEligibleConfirm = "public" },
                                modifier = Modifier.testTag("admin_clear_unpinned_public_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteSweep,
                                    contentDescription = "Clear unpinned public chats",
                                    tint = palette.error,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Clear Unpinned", color = palette.error, fontSize = 11.sp)
                            }
                        }
                    }

                    if (uiState.publicMessages.isEmpty() && !uiState.isLoading) {
                        item(key = "empty_pub") {
                            AdminEmptyBox("No public messages found.", palette)
                        }
                    } else {
                        items(uiState.publicMessages, key = { it.id }) { msg ->
                            AdminChatMessageCard(
                                msg = msg,
                                isConversationPinned = false,
                                palette = palette,
                                onEdit = { editingMessage = msg },
                                onDelete = { deletingMessage = msg },
                                onTogglePin = { onTogglePinMessage("public", msg.id, !msg.isPinned) }
                            )
                        }
                    }
                }

                AdminChatTab.REPORTS -> {
                    if (uiState.reports.isEmpty() && !uiState.isLoading) {
                        item(key = "empty_reports") {
                            AdminEmptyBox("No reported messages.", palette)
                        }
                    } else {
                        items(uiState.reports, key = { it.id }) { report ->
                            AdminReportCard(
                                report = report,
                                palette = palette,
                                onDismiss = { onResolveReport(report.id, "dismissed", false, false) },
                                onDeleteMessage = { onResolveReport(report.id, "actioned", true, false) },
                                onDeleteAndMute = { onResolveReport(report.id, "actioned", true, true) }
                            )
                        }
                    }
                }
            }

            item(key = "bottom_pad") { Spacer(modifier = Modifier.height(24.dp)) }
        }
    }

    // Edit Message Dialog (Admin)
    editingMessage?.let { msg ->
        var draft by remember(msg.id) { mutableStateOf(msg.content) }
        AlertDialog(
            onDismissRequest = { editingMessage = null },
            containerColor = palette.card,
            title = { Text("Edit Message", color = palette.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { if (it.length <= 2000) draft = it },
                    maxLines = 4,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = palette.accent,
                        unfocusedBorderColor = palette.border,
                        focusedTextColor = palette.textPrimary,
                        unfocusedTextColor = palette.textPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val scope = msg.scope
                        val id = msg.id
                        val text = draft.trim()
                        editingMessage = null
                        if (text.isNotEmpty()) onEditMessage(scope, id, text)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = Color.White)
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { editingMessage = null }) {
                    Text("Cancel", color = palette.textSecondary)
                }
            }
        )
    }

    // Permanent Single Message Delete Confirmation
    deletingMessage?.let { msg ->
        AlertDialog(
            onDismissRequest = { deletingMessage = null },
            containerColor = palette.card,
            title = { Text("Delete Message Permanently?", color = palette.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) },
            text = { Text("This removes the message and any attachment permanently.", color = palette.textSecondary, fontSize = 12.5.sp) },
            confirmButton = {
                Button(
                    onClick = {
                        val scope = msg.scope
                        val id = msg.id
                        deletingMessage = null
                        onDeleteMessage(scope, id)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.error, contentColor = Color.White)
                ) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { deletingMessage = null }) {
                    Text("Cancel", color = palette.textSecondary)
                }
            }
        )
    }

    // Permanent Conversation Delete Confirmation (works even for Pinned Conversations!)
    deletingConversation?.let { conv ->
        AlertDialog(
            onDismissRequest = { deletingConversation = null },
            containerColor = palette.card,
            title = {
                Text(
                    text = if (conv.isPinned) "Delete Pinned Conversation?" else "Delete Conversation Permanently?",
                    color = palette.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Text(
                    text = "This permanently deletes the entire private conversation with ${conv.userDisplayName}, including all messages and attachments.",
                    color = palette.textSecondary,
                    fontSize = 12.5.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val id = conv.id
                        deletingConversation = null
                        onDeleteConversation(id)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.error, contentColor = Color.White),
                    modifier = Modifier.testTag("admin_confirm_delete_conversation_button")
                ) { Text("Delete Forever") }
            },
            dismissButton = {
                TextButton(onClick = { deletingConversation = null }) {
                    Text("Cancel", color = palette.textSecondary)
                }
            }
        )
    }

    // Clear Eligible Unpinned Chats Confirmation
    showClearEligibleConfirm?.let { scope ->
        AlertDialog(
            onDismissRequest = { showClearEligibleConfirm = null },
            containerColor = palette.card,
            title = { Text("Clear Unpinned Chats?", color = palette.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Text(
                    text = "Deletes all unpinned $scope messages/conversations. Pinned items remain protected.",
                    color = palette.textSecondary,
                    fontSize = 12.5.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showClearEligibleConfirm = null
                        onClearEligibleChats(scope)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = palette.error, contentColor = Color.White)
                ) { Text("Clear") }
            },
            dismissButton = {
                TextButton(onClick = { showClearEligibleConfirm = null }) {
                    Text("Cancel", color = palette.textSecondary)
                }
            }
        )
    }
}

@Composable
private fun AdminPrivateConversationDetailView(
    conversation: ChatPrivateConversation,
    messages: List<ChatMessage>,
    isSubmitting: Boolean,
    palette: AdminPalette,
    onBack: () -> Unit,
    onTogglePinConversation: () -> Unit,
    onChangeStatus: (String) -> Unit,
    onRequestDeleteConversation: () -> Unit,
    onSendReply: (String) -> Unit,
    onEditMessage: (ChatMessage) -> Unit,
    onDeleteMessage: (ChatMessage) -> Unit,
    onTogglePinMessage: (ChatMessage) -> Unit
) {
    var replyDraft by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("admin_private_thread_view")
    ) {
        // Conversation Header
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
                    onClick = onBack,
                    modifier = Modifier.testTag("admin_thread_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back to conversations",
                        tint = palette.textPrimary
                    )
                }
                Column {
                    Text(
                        text = conversation.userDisplayName,
                        color = palette.textPrimary,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (conversation.isPinned) {
                            "Pinned (Protected from 48h auto-delete)"
                        } else {
                            "ID: ${conversation.userInstallationId.take(8)}…"
                        },
                        color = if (conversation.isPinned) palette.warning else palette.textMuted,
                        fontSize = 10.5.sp
                    )
                }
            }
            Row {
                IconButton(
                    onClick = onTogglePinConversation,
                    modifier = Modifier.testTag("admin_thread_pin_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PushPin,
                        contentDescription = if (conversation.isPinned) "Unpin conversation" else "Pin conversation",
                        tint = if (conversation.isPinned) palette.warning else palette.textMuted,
                        modifier = Modifier.size(19.dp)
                    )
                }
                IconButton(
                    onClick = onRequestDeleteConversation,
                    modifier = Modifier.testTag("admin_thread_delete_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteForever,
                        contentDescription = "Delete conversation permanently",
                        tint = palette.error,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // Status Chips (Open | In Progress | Resolved)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("open" to "Open", "in_progress" to "In Progress", "resolved" to "Resolved").forEach { (key, label) ->
                val selected = conversation.status == key
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (selected) palette.accent.copy(alpha = 0.16f) else palette.card,
                    border = BorderStroke(1.dp, if (selected) palette.accent else palette.border),
                    modifier = Modifier
                        .clickable { onChangeStatus(key) }
                        .testTag("admin_conv_status_$key")
                ) {
                    Text(
                        text = label,
                        color = if (selected) palette.accent else palette.textSecondary,
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
        }

        HorizontalDivider(color = palette.border)

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (messages.isEmpty()) {
                item(key = "no_msgs") {
                    AdminEmptyBox("No messages in this conversation.", palette)
                }
            } else {
                items(messages, key = { it.id }) { msg ->
                    AdminChatMessageCard(
                        msg = msg,
                        isConversationPinned = conversation.isPinned,
                        palette = palette,
                        onEdit = { onEditMessage(msg) },
                        onDelete = { onDeleteMessage(msg) },
                        onTogglePin = { onTogglePinMessage(msg) }
                    )
                }
            }
        }

        HorizontalDivider(color = palette.border)

        // Admin Private Reply Input Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = replyDraft,
                onValueChange = { if (it.length <= 2000) replyDraft = it },
                placeholder = { Text("Reply privately to ${conversation.userDisplayName}...", fontSize = 12.5.sp) },
                maxLines = 3,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = palette.accent,
                    unfocusedBorderColor = palette.border,
                    focusedContainerColor = palette.card,
                    unfocusedContainerColor = palette.card,
                    focusedTextColor = palette.textPrimary,
                    unfocusedTextColor = palette.textPrimary
                ),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .weight(1f)
                    .testTag("admin_private_reply_input")
            )
            Surface(
                shape = CircleShape,
                color = if (replyDraft.trim().isNotEmpty()) palette.accent else palette.cardElevated,
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .clickable(enabled = replyDraft.trim().isNotEmpty() && !isSubmitting) {
                        val txt = replyDraft.trim()
                        replyDraft = ""
                        onSendReply(txt)
                    }
                    .testTag("admin_private_reply_send")
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Send,
                        contentDescription = "Send Admin reply",
                        tint = if (replyDraft.trim().isNotEmpty()) Color.White else palette.textMuted,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun AdminChatStatPill(
    label: String,
    value: String,
    accent: Color,
    palette: AdminPalette,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(11.dp),
        color = palette.card,
        border = BorderStroke(1.dp, palette.border),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(text = value, color = accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text(text = label, color = palette.textMuted, fontSize = 10.sp, maxLines = 1)
        }
    }
}

@Composable
private fun AdminPrivateConversationCard(
    conv: ChatPrivateConversation,
    palette: AdminPalette,
    onOpen: () -> Unit,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(13.dp),
        color = palette.card,
        border = BorderStroke(1.dp, if (conv.isPinned) palette.warning.copy(alpha = 0.5f) else palette.border),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .testTag("admin_conv_card_${conv.id}")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    if (conv.isPinned) {
                        Icon(
                            imageVector = Icons.Rounded.PushPin,
                            contentDescription = "Pinned",
                            tint = palette.warning,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    Text(
                        text = conv.userDisplayName,
                        color = palette.textPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (conv.unreadByAdmin > 0) {
                        Surface(shape = CircleShape, color = palette.error) {
                            Text(
                                text = conv.unreadByAdmin.toString(),
                                color = Color.White,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = palette.accent.copy(alpha = 0.14f)
                    ) {
                        Text(
                            text = conv.status.replace('_', ' ').uppercase(Locale.US),
                            color = palette.accent,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    IconButton(onClick = onTogglePin, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.PushPin,
                            contentDescription = "Pin or unpin",
                            tint = if (conv.isPinned) palette.warning else palette.textMuted,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Delete conversation",
                            tint = palette.error,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
            if (!conv.lastMessagePreview.isNullOrBlank()) {
                Text(
                    text = conv.lastMessagePreview,
                    color = palette.textSecondary,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = formatAdminTimestamp(conv.lastMessageAtIso),
                color = palette.textMuted,
                fontSize = 10.sp
            )
        }
    }
}

@Composable
private fun AdminChatMessageCard(
    msg: ChatMessage,
    isConversationPinned: Boolean,
    palette: AdminPalette,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onTogglePin: () -> Unit
) {
    val remaining = ChatRetentionFormatter.formatRemainingTime(
        expiresAtIso = msg.expiresAtIso,
        isPinned = msg.isPinned,
        isConversationPinned = isConversationPinned
    )
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (msg.isAdmin) palette.accent.copy(alpha = 0.10f) else palette.card,
        border = BorderStroke(1.dp, if (msg.isPinned) palette.warning.copy(alpha = 0.5f) else palette.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("admin_msg_card_${msg.id}")
    ) {
        Column(
            modifier = Modifier.padding(11.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = msg.senderName,
                        color = if (msg.isAdmin) palette.stableColor else palette.accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (msg.isAdmin) {
                        Text("ADMIN", color = palette.stableColor, fontSize = 9.5.sp, fontWeight = FontWeight.Bold)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        Icon(
                            imageVector = if (msg.isPinned || isConversationPinned) Icons.Rounded.PushPin else Icons.Rounded.Schedule,
                            contentDescription = "Expiry",
                            tint = if (msg.isPinned || isConversationPinned) palette.warning else palette.textMuted,
                            modifier = Modifier.size(11.dp)
                        )
                        Text(
                            text = remaining,
                            color = if (msg.isPinned || isConversationPinned) palette.warning else palette.textMuted,
                            fontSize = 10.sp
                        )
                    }
                }
                Row {
                    IconButton(onClick = onTogglePin, modifier = Modifier.size(30.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.PushPin,
                            contentDescription = if (msg.isPinned) "Unpin" else "Pin",
                            tint = if (msg.isPinned) palette.warning else palette.textMuted,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                    IconButton(onClick = onEdit, modifier = Modifier.size(30.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = "Edit",
                            tint = palette.accent,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                    IconButton(onClick = onDelete, modifier = Modifier.size(30.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "Delete",
                            tint = palette.error,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
            Text(
                text = if (msg.isDeleted) "Deleted message" else msg.content,
                color = if (msg.isDeleted) palette.textMuted else palette.textPrimary,
                fontSize = 12.5.sp,
                fontStyle = if (msg.isDeleted) FontStyle.Italic else FontStyle.Normal
            )
            Text(
                text = formatAdminTimestamp(msg.createdAtIso) + if (msg.isEdited) " • edited" else "",
                color = palette.textMuted,
                fontSize = 10.sp
            )
        }
    }
}

@Composable
private fun AdminReportCard(
    report: ChatReportItem,
    palette: AdminPalette,
    onDismiss: () -> Unit,
    onDeleteMessage: () -> Unit,
    onDeleteAndMute: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = palette.card,
        border = BorderStroke(1.dp, palette.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("admin_report_card_${report.id}")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Flag,
                        contentDescription = "Reported message",
                        tint = palette.warning,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = "${report.scope.uppercase(Locale.US)} • ${report.status.uppercase(Locale.US)}",
                        color = palette.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Text(text = formatAdminTimestamp(report.createdAtIso), color = palette.textMuted, fontSize = 10.sp)
            }
            Text(text = report.reason, color = palette.textSecondary, fontSize = 12.sp)
            if (report.status == "open") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Dismiss", color = palette.textSecondary, fontSize = 11.sp)
                    }
                    TextButton(onClick = onDeleteMessage) {
                        Text("Delete Msg", color = palette.warning, fontSize = 11.sp)
                    }
                    TextButton(onClick = onDeleteAndMute) {
                        Text("Delete & Mute", color = palette.error, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminEmptyBox(text: String, palette: AdminPalette) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = palette.card,
        border = BorderStroke(1.dp, palette.border),
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = text,
            color = palette.textMuted,
            fontSize = 12.5.sp,
            modifier = Modifier.padding(18.dp)
        )
    }
}
