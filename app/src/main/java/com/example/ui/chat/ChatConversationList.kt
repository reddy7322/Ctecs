package com.example.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.chat.AdminChatFilter
import com.example.chat.ChatMessage
import com.example.chat.ChatPrivateConversation
import java.util.Locale

@Composable
internal fun ChatConversationListView(
    isAdminMode: Boolean,
    showPublicEntry: Boolean,
    searchQuery: String,
    publicMessages: List<ChatMessage>,
    userPrivateConversation: ChatPrivateConversation?,
    userUnreadPrivateCount: Int,
    adminConversations: List<ChatPrivateConversation>,
    adminFilter: AdminChatFilter,
    palette: ChatPalette,
    onOpenPublic: () -> Unit,
    onOpenUserPrivate: () -> Unit,
    onOpenAdminConversation: (ChatPrivateConversation) -> Unit,
    onSelectAdminFilter: (AdminChatFilter) -> Unit,
    onRequestClearUnpinned: () -> Unit
) {
    val q = searchQuery.trim().lowercase(Locale.US)
    val latestPublic = publicMessages.lastOrNull { !it.isDeleted } ?: publicMessages.lastOrNull()
    val showPublic = showPublicEntry && (
        q.isEmpty() ||
            "public".contains(q) ||
            (latestPublic?.content?.lowercase(Locale.US)?.contains(q) == true) ||
            (latestPublic?.senderName?.lowercase(Locale.US)?.contains(q) == true)
        )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("chat_conversation_list")
    ) {
        if (isAdminMode) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AdminChatFilter.entries.forEach { f ->
                        val selected = adminFilter == f
                        Text(
                            text = f.label,
                            color = if (selected) palette.accent else palette.textMuted,
                            fontSize = 11.5.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (selected) palette.accent.copy(alpha = 0.16f)
                                    else palette.surface
                                )
                                .clickable { onSelectAdminFilter(f) }
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                                .testTag("chat_admin_filter_${f.apiValue}")
                        )
                    }
                }
                IconButton(
                    onClick = onRequestClearUnpinned,
                    modifier = Modifier
                        .size(34.dp)
                        .testTag("chat_admin_clear_unpinned_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteSweep,
                        contentDescription = "Clear unpinned",
                        tint = palette.textMuted,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            HorizontalDivider(color = palette.divider, thickness = 0.5.dp)
        }

        LazyColumn(modifier = Modifier.fillMaxSize()) {
            if (showPublic) {
                item(key = "conv_public") {
                    ConversationRow(
                        title = "Public",
                        preview = latestPublic?.let { "${it.senderName}: ${it.content}" } ?: "No messages",
                        timeLabel = formatChatListTime(latestPublic?.createdAtIso),
                        unreadCount = 0,
                        isPinned = publicMessages.any { it.isPinned && !it.isDeleted },
                        statusColor = null,
                        avatarIcon = Icons.Rounded.Public,
                        avatarTint = palette.accent,
                        initialText = null,
                        palette = palette,
                        tag = "chat_list_item_public",
                        onClick = onOpenPublic
                    )
                    HorizontalDivider(
                        color = palette.divider,
                        thickness = 0.5.dp,
                        modifier = Modifier.padding(start = 70.dp)
                    )
                }
            }

            if (!isAdminMode) {
                val showPrivate = q.isEmpty() ||
                    "admin".contains(q) ||
                    "private".contains(q) ||
                    (userPrivateConversation?.lastMessagePreview?.lowercase(Locale.US)?.contains(q) == true)
                if (showPrivate) {
                    item(key = "conv_user_private") {
                        ConversationRow(
                            title = "Admin",
                            preview = userPrivateConversation?.lastMessagePreview ?: "Private chat",
                            timeLabel = formatChatListTime(userPrivateConversation?.lastMessageAtIso),
                            unreadCount = userUnreadPrivateCount,
                            isPinned = userPrivateConversation?.isPinned == true,
                            statusColor = null,
                            avatarIcon = Icons.Rounded.Lock,
                            avatarTint = palette.adminAccent,
                            initialText = null,
                            palette = palette,
                            tag = "chat_list_item_private_admin",
                            onClick = onOpenUserPrivate
                        )
                        HorizontalDivider(
                            color = palette.divider,
                            thickness = 0.5.dp,
                            modifier = Modifier.padding(start = 70.dp)
                        )
                    }
                }
            } else {
                val filteredConvs = if (q.isEmpty()) {
                    adminConversations
                } else {
                    adminConversations.filter {
                        it.userDisplayName.lowercase(Locale.US).contains(q) ||
                            (it.lastMessagePreview?.lowercase(Locale.US)?.contains(q) == true)
                    }
                }
                if (filteredConvs.isEmpty() && !showPublic) {
                    item(key = "empty_admin_convs") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 48.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("No conversations", color = palette.textMuted, fontSize = 13.sp)
                        }
                    }
                } else {
                    items(filteredConvs, key = { it.id }) { conv ->
                        val statusDot = when (conv.status) {
                            "resolved" -> palette.success
                            "in_progress" -> palette.accent
                            else -> palette.warning
                        }
                        ConversationRow(
                            title = conv.userDisplayName,
                            preview = conv.lastMessagePreview ?: "No messages",
                            timeLabel = formatChatListTime(conv.lastMessageAtIso),
                            unreadCount = conv.unreadByAdmin,
                            isPinned = conv.isPinned,
                            statusColor = statusDot,
                            avatarIcon = null,
                            avatarTint = palette.accent,
                            initialText = conv.userDisplayName.firstOrNull()?.uppercase() ?: "U",
                            palette = palette,
                            tag = "chat_list_item_${conv.id}",
                            onClick = { onOpenAdminConversation(conv) }
                        )
                        HorizontalDivider(
                            color = palette.divider,
                            thickness = 0.5.dp,
                            modifier = Modifier.padding(start = 70.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ConversationRow(
    title: String,
    preview: String,
    timeLabel: String,
    unreadCount: Int,
    isPinned: Boolean,
    statusColor: Color?,
    avatarIcon: ImageVector?,
    avatarTint: Color,
    initialText: String?,
    palette: ChatPalette,
    tag: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 64.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(avatarTint.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center
        ) {
            if (avatarIcon != null) {
                Icon(
                    imageVector = avatarIcon,
                    contentDescription = title,
                    tint = avatarTint,
                    modifier = Modifier.size(21.dp)
                )
            } else {
                Text(
                    text = initialText ?: "U",
                    color = avatarTint,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        Spacer(modifier = Modifier.width(12.dp))

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = title,
                        color = palette.textPrimary,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (statusColor != null) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(statusColor)
                        )
                    }
                }
                if (timeLabel.isNotEmpty()) {
                    Text(
                        text = timeLabel,
                        color = if (unreadCount > 0) palette.accent else palette.textMuted,
                        fontSize = 11.sp
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = preview,
                    color = palette.textSecondary,
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (isPinned) {
                        Icon(
                            imageVector = Icons.Rounded.PushPin,
                            contentDescription = "Pinned",
                            tint = palette.warning,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                    if (unreadCount > 0) {
                        Surface(
                            shape = CircleShape,
                            color = palette.accent
                        ) {
                            Text(
                                text = if (unreadCount > 99) "99+" else unreadCount.toString(),
                                color = Color.White,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
