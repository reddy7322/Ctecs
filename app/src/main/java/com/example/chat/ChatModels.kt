package com.example.chat

import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

enum class ChatNavTab(val key: String, val label: String) {
    CHATS("chats", "Chats"),
    PUBLIC("public", "Public"),
    PRIVATE("private", "Private")
}

enum class ChatSection(val key: String, val label: String) {
    PUBLIC("public", "Public"),
    PRIVATE("private", "Private")
}

enum class AdminChatTab(val key: String, val label: String) {
    PRIVATE("private", "Private"),
    PUBLIC("public", "Public"),
    REPORTS("reports", "Reports")
}

enum class AdminChatFilter(val apiValue: String, val label: String) {
    ALL("all", "All"),
    UNREAD("unread", "Unread"),
    PINNED("pinned", "Pinned"),
    ACTIVE("active", "Active"),
    RESOLVED("resolved", "Resolved")
}

data class ChatTypingUser(
    val displayName: String,
    val isAdmin: Boolean = false
)

data class ChatAttachment(
    val id: String,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Int = 0,
    val signedUrl: String? = null
)

data class PendingChatAttachment(
    val fileName: String,
    val mimeType: String,
    val base64Data: String,
    val sizeBytes: Int
)

data class ChatMessage(
    val id: String,
    val clientMessageId: String? = null,
    val scope: String = "public", // "public" | "private"
    val conversationId: String? = null,
    val senderInstallationId: String? = null,
    val senderName: String,
    val senderRole: String = "user", // "user" | "admin"
    val content: String,
    val replyToId: String? = null,
    val replyPreviewSender: String? = null,
    val replyPreviewText: String? = null,
    val forwardedFromSender: String? = null,
    val readAtIso: String? = null,
    val isAnnouncement: Boolean = false,
    val isPinned: Boolean = false,
    val pinnedAtIso: String? = null,
    val isEdited: Boolean = false,
    val editedAtIso: String? = null,
    val isDeleted: Boolean = false,
    val deletedAtIso: String? = null,
    val createdAtIso: String,
    val expiresAtIso: String? = null,
    val attachments: List<ChatAttachment> = emptyList(),
    val isPendingOffline: Boolean = false
) {
    val isAdmin: Boolean get() = senderRole.equals("admin", ignoreCase = true)
    val isReadByRecipient: Boolean get() = !readAtIso.isNullOrBlank()
}

data class ChatPrivateConversation(
    val id: String,
    val userInstallationId: String,
    val userDisplayName: String,
    val status: String = "open", // "open" | "in_progress" | "resolved"
    val isPinned: Boolean = false,
    val pinnedAtIso: String? = null,
    val unreadByUser: Int = 0,
    val unreadByAdmin: Int = 0,
    val lastMessagePreview: String? = null,
    val lastMessageAtIso: String = "",
    val createdAtIso: String = ""
)

data class ChatReportItem(
    val id: String,
    val scope: String,
    val messageId: String,
    val reporterInstallationId: String,
    val reason: String,
    val status: String = "open",
    val createdAtIso: String = ""
)

data class AdminChatOverview(
    val totalPrivateConversations: Int = 0,
    val unreadPrivateMessages: Int = 0,
    val pinnedConversations: Int = 0,
    val openConversations: Int = 0,
    val inProgressConversations: Int = 0,
    val resolvedConversations: Int = 0,
    val totalPublicMessages: Int = 0,
    val openReports: Int = 0,
    val onlineUsers: Int = 0
)

data class UserChatUiState(
    val installationId: String = "",
    val displayName: String = "",
    val hasEnteredChat: Boolean = false,
    val activeNavTab: ChatNavTab = ChatNavTab.CHATS,
    val activeSection: ChatSection = ChatSection.PUBLIC,
    val searchQuery: String = "",
    val isLoading: Boolean = false,
    val isSending: Boolean = false,
    val errorMessage: String? = null,
    val statusNotice: String? = null,
    val onlineUsersCount: Int = 0,
    val unreadPrivateCount: Int = 0,
    val pendingOfflineCount: Int = 0,
    val notificationsEnabled: Boolean = true,
    val publicMessages: List<ChatMessage> = emptyList(),
    val publicTypingUsers: List<ChatTypingUser> = emptyList(),
    val privateConversation: ChatPrivateConversation? = null,
    val privateMessages: List<ChatMessage> = emptyList(),
    val privateTypingUsers: List<ChatTypingUser> = emptyList(),
    val replyingTo: ChatMessage? = null,
    val editingMessage: ChatMessage? = null,
    val forwardingMessage: ChatMessage? = null,
    val pendingAttachment: PendingChatAttachment? = null
)

data class AdminChatUiState(
    val activeTab: AdminChatTab = AdminChatTab.PRIVATE,
    val filter: AdminChatFilter = AdminChatFilter.ALL,
    val searchQuery: String = "",
    val isLoading: Boolean = false,
    val isSubmitting: Boolean = false,
    val errorMessage: String? = null,
    val statusNotice: String? = null,
    val overview: AdminChatOverview = AdminChatOverview(),
    val publicMessages: List<ChatMessage> = emptyList(),
    val publicTypingUsers: List<ChatTypingUser> = emptyList(),
    val privateConversations: List<ChatPrivateConversation> = emptyList(),
    val selectedConversation: ChatPrivateConversation? = null,
    val selectedConversationMessages: List<ChatMessage> = emptyList(),
    val selectedConversationTypingUsers: List<ChatTypingUser> = emptyList(),
    val reports: List<ChatReportItem> = emptyList(),
    val replyingTo: ChatMessage? = null,
    val editingMessage: ChatMessage? = null,
    val pendingAttachment: PendingChatAttachment? = null
)

object ChatNameValidator {
    private val reservedNames = setOf(
        "admin",
        "administrator",
        "ctecs admin",
        "ctecsadmin",
        "ctecs support",
        "support admin",
        "system",
        "moderator",
        "mod",
        "root",
        "official admin",
        "staff"
    )

    fun isReservedAdminDisplayName(name: String): Boolean {
        val normalized = name.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()
        val compact = normalized.replace(" ", "")
        if (normalized in reservedNames || compact in reservedNames) return true
        return normalized == "admin" ||
            normalized.startsWith("admin ") ||
            normalized.endsWith(" admin") ||
            normalized.contains("ctecs admin") ||
            normalized.contains("administrator")
    }
}

object ChatRetentionFormatter {
    const val RETENTION_HOURS = 48L
    const val RETENTION_MS = RETENTION_HOURS * 60L * 60L * 1000L

    fun parseIsoEpochMs(iso: String?): Long? {
        if (iso.isNullOrBlank()) return null
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss.SSSX",
            "yyyy-MM-dd'T'HH:mm:ssX"
        )
        for (p in patterns) {
            val parsed = runCatching {
                SimpleDateFormat(p, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }.parse(iso)?.time
            }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }

    /**
     * Computes the compact remaining-time badge before automatic 48-hour deletion.
     * Pinned messages and messages inside pinned conversations are protected until unpinned.
     * Once unpinned, the original expiresAtIso applies without restarting the 48-hour timer.
     */
    fun formatRemainingTime(
        expiresAtIso: String?,
        isPinned: Boolean,
        isConversationPinned: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): String {
        if (isPinned || isConversationPinned) return "Pinned"
        val expiryMs = parseIsoEpochMs(expiresAtIso) ?: return "48h"
        val remainingMs = expiryMs - nowMs
        if (remainingMs <= 0L) return "Expiring"
        val totalMinutes = remainingMs / 60_000L
        val hours = totalMinutes / 60L
        val mins = totalMinutes % 60L
        return when {
            hours >= 1L -> "${hours}h ${mins}m"
            mins >= 1L -> "${mins}m"
            else -> "<1m"
        }
    }

    fun isExpiredForAutoDeletion(
        expiresAtIso: String?,
        isPinned: Boolean,
        isConversationPinned: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (isPinned || isConversationPinned) return false
        val expiryMs = parseIsoEpochMs(expiresAtIso) ?: return false
        return nowMs >= expiryMs
    }
}
