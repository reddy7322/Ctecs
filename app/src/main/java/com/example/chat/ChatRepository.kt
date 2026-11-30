package com.example.chat

import android.content.Context
import android.util.Base64
import com.example.admin.AdminResult
import com.example.admin.SupabaseConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit

data class ChatHttpResult(
    val statusCode: Int,
    val body: String
) {
    val isSuccess: Boolean get() = statusCode in 200..299
}

interface ChatTransport {
    suspend fun post(
        url: String,
        publishableKey: String,
        bearerToken: String?,
        jsonBody: String
    ): ChatHttpResult
}

class OkHttpChatTransport(
    private val client: OkHttpClient = com.example.network.CtecsHttpClient.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()
) : ChatTransport {
    override suspend fun post(
        url: String,
        publishableKey: String,
        bearerToken: String?,
        jsonBody: String
    ): ChatHttpResult = withContext(Dispatchers.IO) {
        val builder = Request.Builder()
            .url(url)
            .post(jsonBody.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("Content-Type", "application/json")
            .header("apikey", publishableKey)

        if (!bearerToken.isNullOrBlank()) {
            builder.header("Authorization", "Bearer $bearerToken")
            builder.header("x-admin-session", bearerToken)
        } else {
            builder.header("Authorization", "Bearer $publishableKey")
        }

        client.newCall(builder.build()).execute().use { resp ->
            ChatHttpResult(
                statusCode = resp.code,
                body = resp.body?.string().orEmpty()
            )
        }
    }
}

data class PublicMessagesResult(
    val messages: List<ChatMessage>,
    val onlineUsersCount: Int,
    val unreadPrivateCount: Int,
    val privateConversation: ChatPrivateConversation? = null,
    val typingUsers: List<ChatTypingUser> = emptyList()
)

data class AdminPublicMessagesResult(
    val messages: List<ChatMessage>,
    val typingUsers: List<ChatTypingUser> = emptyList()
)

data class PrivateConversationResult(
    val conversation: ChatPrivateConversation?,
    val messages: List<ChatMessage>,
    val typingUsers: List<ChatTypingUser> = emptyList()
)

data class ChatUnreadPollResult(
    val unreadPrivateCount: Int,
    val latestAdminReplyId: String?,
    val latestAdminReplyContent: String?,
    val onlineUsersCount: Int
)

/**
 * Complete CTECS Public & Private Chat Repository + Admin Chat Management client.
 *
 * Guarantees:
 * - Persists user display name, background random installation UUID, per-install secret chat_token,
 *   cached message history, and offline message queue locally on the device.
 * - Deduplicates offline message retries via unique client_message_id UUIDs.
 * - Uses ONLY Supabase Publishable Key + per-install chat_token for user actions, and ephemeral
 *   server-authenticated Admin session Bearer token for Admin Chat Management actions.
 */
class ChatRepository(
    private val context: Context,
    private val installationIdProvider: () -> String,
    private val transport: ChatTransport = OkHttpChatTransport(),
    private val chatEndpointProvider: () -> String = { SupabaseConfig.chatFunctionUrl },
    private val adminEndpointProvider: () -> String = { SupabaseConfig.adminFunctionUrl },
    private val publishableKeyProvider: () -> String = { SupabaseConfig.publishableKey },
    private val clockProvider: () -> Long = { System.currentTimeMillis() }
) {
    companion object {
        private const val PREFS_NAME = "ctecs_chat_store"
        private const val KEY_CHAT_TOKEN = "chat_token"
        private const val KEY_DISPLAY_NAME = "display_name"
        private const val KEY_OFFLINE_OUTBOX = "offline_outbox_json"
        private const val KEY_CACHED_PUBLIC = "cached_public_messages_json"
        private const val KEY_CACHED_PRIVATE = "cached_private_messages_json"
        private const val MAX_OUTBOX_ITEMS = 30
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val outboxMutex = Mutex()

    fun getInstallationId(): String = installationIdProvider()

    fun getSavedDisplayName(): String = prefs.getString(KEY_DISPLAY_NAME, "").orEmpty().trim()

    fun hasEnteredChat(): Boolean = getSavedDisplayName().length >= 2

    fun saveDisplayNameLocally(name: String) {
        val clean = name.replace(Regex("\\s+"), " ").trim().take(40)
        if (clean.length >= 2) {
            prefs.edit().putString(KEY_DISPLAY_NAME, clean).apply()
        }
    }

    private fun getOrCreateChatToken(): String {
        val existing = prefs.getString(KEY_CHAT_TOKEN, null)
        if (!existing.isNullOrBlank() && existing.length >= 32) return existing
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        val created = Base64.encodeToString(bytes, Base64.NO_WRAP or Base64.URL_SAFE)
        prefs.edit().putString(KEY_CHAT_TOKEN, created).apply()
        return created
    }

    fun getPendingOfflineCount(): Int = readOutbox().size

    fun getCachedPublicMessages(): List<ChatMessage> =
        readCachedMessages(KEY_CACHED_PUBLIC) + readPendingMessagesForScope("public")

    fun getCachedPrivateMessages(): List<ChatMessage> =
        readCachedMessages(KEY_CACHED_PRIVATE) + readPendingMessagesForScope("private")

    // =========================================================================
    // USER CHAT OPERATIONS (Public & Private)
    // =========================================================================

    suspend fun enterChatWithDisplayName(displayName: String): AdminResult<Int> {
        val clean = displayName.replace(Regex("\\s+"), " ").trim().take(40)
        if (clean.length < 2) {
            return AdminResult.Failure("Please enter a display name (at least 2 characters).")
        }
        if (ChatNameValidator.isReservedAdminDisplayName(clean)) {
            return AdminResult.Failure("This display name is reserved for Administrators.")
        }
        saveDisplayNameLocally(clean)
        val payload = baseUserPayload("register_user").apply {
            put("display_name", clean)
        }
        return when (val res = callChatEndpoint(payload)) {
            is AdminResult.Success -> AdminResult.Success(res.data.optInt("unread_private_count", 0))
            is AdminResult.Unauthorized -> res
            is AdminResult.Failure -> res
        }
    }

    suspend fun pollUnread(): AdminResult<ChatUnreadPollResult> {
        if (!hasEnteredChat()) {
            return AdminResult.Success(ChatUnreadPollResult(0, null, null, 1))
        }
        val payload = baseUserPayload("poll_unread")
        return when (val res = callChatEndpoint(payload)) {
            is AdminResult.Success -> {
                val reply = res.data.optJSONObject("latest_admin_reply")
                AdminResult.Success(
                    ChatUnreadPollResult(
                        unreadPrivateCount = res.data.optInt("unread_private_count", 0),
                        latestAdminReplyId = reply?.optNullableString("id"),
                        latestAdminReplyContent = reply?.optNullableString("content"),
                        onlineUsersCount = res.data.optInt("online_users_count", 1)
                    )
                )
            }
            is AdminResult.Unauthorized -> res
            is AdminResult.Failure -> res
        }
    }

    suspend fun fetchPublicMessages(search: String = ""): AdminResult<PublicMessagesResult> {
        flushOfflineOutbox()
        val payload = baseUserPayload("get_public_messages").apply {
            put("limit", 120)
            if (search.isNotBlank()) put("search", search.trim())
        }
        return when (val res = callChatEndpoint(payload)) {
            is AdminResult.Success -> {
                val arr = res.data.optJSONArray("messages") ?: JSONArray()
                val remote = parseMessageArray(arr, "public")
                if (search.isBlank()) saveCachedMessages(KEY_CACHED_PUBLIC, arr)
                val merged = if (search.isBlank()) mergeWithPendingOffline(remote, "public") else remote
                val privConv = res.data.optJSONObject("private_conversation")?.let { parseConversation(it) }
                val typing = parseTypingArray(res.data.optJSONArray("typing_users"))
                AdminResult.Success(
                    PublicMessagesResult(
                        messages = merged,
                        onlineUsersCount = res.data.optInt("online_users_count", 0),
                        unreadPrivateCount = res.data.optInt("unread_private_count", 0),
                        privateConversation = privConv,
                        typingUsers = typing
                    )
                )
            }
            is AdminResult.Unauthorized -> res
            is AdminResult.Failure -> res
        }
    }

    suspend fun fetchPrivateConversation(markRead: Boolean = true): AdminResult<PrivateConversationResult> {
        flushOfflineOutbox()
        val payload = baseUserPayload("get_private_conversation").apply {
            put("mark_read", markRead)
        }
        return when (val res = callChatEndpoint(payload)) {
            is AdminResult.Success -> {
                val conv = res.data.optJSONObject("conversation")?.let { parseConversation(it) }
                val arr = res.data.optJSONArray("messages") ?: JSONArray()
                val remote = parseMessageArray(arr, "private")
                saveCachedMessages(KEY_CACHED_PRIVATE, arr)
                val merged = mergeWithPendingOffline(remote, "private")
                val typing = parseTypingArray(res.data.optJSONArray("typing_users"))
                AdminResult.Success(PrivateConversationResult(conv, merged, typing))
            }
            is AdminResult.Unauthorized -> res
            is AdminResult.Failure -> res
        }
    }

    /**
     * Sends a public or private message immediately; if offline or network fails, queues it
     * with a stable client_message_id UUID so automatic retry never creates duplicates.
     */
    suspend fun sendMessage(
        scope: ChatSection,
        content: String,
        replyTo: ChatMessage? = null,
        attachment: PendingChatAttachment? = null,
        forwardedFromSender: String? = null
    ): AdminResult<ChatMessage> {
        val cleanContent = content.trim().take(2000)
        if (cleanContent.isEmpty() && attachment == null) {
            return AdminResult.Failure("Type a message or attach a file.")
        }
        val clientMessageId = UUID.randomUUID().toString()
        val nowMs = clockProvider()
        val nowIso = formatIsoUtc(nowMs)
        val expiresIso = formatIsoUtc(nowMs + ChatRetentionFormatter.RETENTION_MS)
        val action = if (scope == ChatSection.PUBLIC) "send_public_message" else "send_private_message"

        val payload = baseUserPayload(action).apply {
            put("client_message_id", clientMessageId)
            put("content", cleanContent)
            if (replyTo != null && !replyTo.isPendingOffline) {
                put("reply_to_id", replyTo.id)
            }
            if (!forwardedFromSender.isNullOrBlank()) {
                put("forwarded_from_sender", forwardedFromSender.trim().take(40))
            }
            if (attachment != null) {
                put("attachment", JSONObject().apply {
                    put("file_name", attachment.fileName)
                    put("mime_type", attachment.mimeType)
                    put("base64_data", attachment.base64Data)
                })
            }
        }

        val pendingLocal = ChatMessage(
            id = "pending-$clientMessageId",
            clientMessageId = clientMessageId,
            scope = scope.key,
            senderInstallationId = getInstallationId(),
            senderName = getSavedDisplayName().ifBlank { "Me" },
            senderRole = "user",
            content = cleanContent.ifEmpty { "[Attachment]" },
            replyToId = replyTo?.id,
            replyPreviewSender = replyTo?.senderName,
            replyPreviewText = replyTo?.content?.take(120),
            forwardedFromSender = forwardedFromSender?.trim()?.takeIf { it.isNotBlank() },
            createdAtIso = nowIso,
            expiresAtIso = expiresIso,
            isPendingOffline = true
        )

        return when (val res = callChatEndpointRaw(payload)) {
            is TransportOutcome.Success -> {
                val msgObj = res.data.optJSONObject("message")
                if (msgObj != null) {
                    AdminResult.Success(parseMessage(msgObj, scope.key))
                } else {
                    AdminResult.Success(pendingLocal.copy(isPendingOffline = false))
                }
            }
            is TransportOutcome.Unauthorized -> AdminResult.Unauthorized(res.message)
            is TransportOutcome.ClientFailure -> AdminResult.Failure(res.message)
            is TransportOutcome.RetryableFailure -> {
                // Queue offline cleanly for deduplicated retry when connectivity returns
                enqueueOutbox(payload, scope.key, pendingLocal)
                AdminResult.Success(pendingLocal)
            }
        }
    }

    suspend fun flushOfflineOutbox(): Int = outboxMutex.withLock {
        val items = readOutbox().toMutableList()
        if (items.isEmpty()) return@withLock 0
        var syncedCount = 0
        val remaining = mutableListOf<JSONObject>()

        for (i in items.indices) {
            val wrapper = items[i]
            val payload = wrapper.optJSONObject("payload") ?: continue
            // Refresh display name in case user updated it while offline
            payload.put("display_name", getSavedDisplayName())
            when (callChatEndpointRaw(payload)) {
                is TransportOutcome.Success -> {
                    syncedCount++
                }
                is TransportOutcome.Unauthorized,
                is TransportOutcome.ClientFailure -> {
                    // Drop permanently rejected item (e.g. 400 validation / 401 / 403 / 404) so it cannot block the queue
                }
                is TransportOutcome.RetryableFailure -> {
                    // Network or server still unavailable — keep this and remaining items in order
                    remaining.addAll(items.subList(i, items.size))
                    break
                }
            }
        }

        saveOutbox(remaining)
        syncedCount
    }

    suspend fun editOwnMessage(scope: ChatSection, messageId: String, newContent: String): AdminResult<ChatMessage> {
        val action = if (scope == ChatSection.PUBLIC) "edit_public_message" else "edit_private_message"
        val payload = baseUserPayload(action).apply {
            put("message_id", messageId)
            put("content", newContent.trim().take(2000))
        }
        return when (val res = callChatEndpoint(payload)) {
            is AdminResult.Success -> {
                val msgObj = res.data.optJSONObject("message")
                    ?: return AdminResult.Failure("Edited message was not returned.")
                AdminResult.Success(parseMessage(msgObj, scope.key))
            }
            is AdminResult.Unauthorized -> res
            is AdminResult.Failure -> res
        }
    }

    suspend fun deleteOwnMessage(scope: ChatSection, messageId: String): AdminResult<Unit> {
        val action = if (scope == ChatSection.PUBLIC) "delete_public_message" else "delete_private_message"
        val payload = baseUserPayload(action).apply {
            put("message_id", messageId)
        }
        return when (val res = callChatEndpoint(payload)) {
            is AdminResult.Success -> AdminResult.Success(Unit)
            is AdminResult.Unauthorized -> res
            is AdminResult.Failure -> res
        }
    }

    suspend fun deleteOwnPrivateConversation(): AdminResult<Unit> {
        val payload = baseUserPayload("delete_own_private_conversation")
        return when (val res = callChatEndpoint(payload)) {
            is AdminResult.Success -> {
                prefs.edit().remove(KEY_CACHED_PRIVATE).apply()
                AdminResult.Success(Unit)
            }
            is AdminResult.Unauthorized -> res
            is AdminResult.Failure -> res
        }
    }

    suspend fun reportMessage(scope: ChatSection, messageId: String, reason: String): AdminResult<Unit> {
        val payload = baseUserPayload("report_message").apply {
            put("scope", scope.key)
            put("message_id", messageId)
            put("reason", reason.trim().take(400))
        }
        return when (val res = callChatEndpoint(payload)) {
            is AdminResult.Success -> AdminResult.Success(Unit)
            is AdminResult.Unauthorized -> res
            is AdminResult.Failure -> res
        }
    }

    suspend fun togglePinOwnPrivateMessage(messageId: String, isPinned: Boolean): AdminResult<Unit> {
        val payload = baseUserPayload("toggle_pin_own_private_message").apply {
            put("message_id", messageId)
            put("is_pinned", isPinned)
        }
        return when (val res = callChatEndpoint(payload)) {
            is AdminResult.Success -> AdminResult.Success(Unit)
            is AdminResult.Unauthorized -> res
            is AdminResult.Failure -> res
        }
    }

    suspend fun sendTypingStatus(scope: ChatSection, isTyping: Boolean) {
        if (!hasEnteredChat()) return
        val payload = baseUserPayload("set_typing").apply {
            put("scope", scope.key)
            put("is_typing", isTyping)
        }
        runCatching { callChatEndpoint(payload) }
    }

    // =========================================================================
    // ADMIN CHAT MANAGEMENT OPERATIONS (strictly authenticated Admin Bearer)
    // =========================================================================

    suspend fun adminFetchOverview(adminToken: String): AdminResult<AdminChatOverview> {
        val payload = JSONObject().put("action", "chat_overview")
        return when (val res = callAdminEndpoint(adminToken, payload)) {
            is AdminResult.Success -> {
                val o = res.data.optJSONObject("overview") ?: JSONObject()
                AdminResult.Success(
                    AdminChatOverview(
                        totalPrivateConversations = o.optInt("total_private_conversations", 0),
                        unreadPrivateMessages = o.optInt("unread_private_messages", 0),
                        pinnedConversations = o.optInt("pinned_conversations", 0),
                        openConversations = o.optInt("open_conversations", 0),
                        inProgressConversations = o.optInt("in_progress_conversations", 0),
                        resolvedConversations = o.optInt("resolved_conversations", 0),
                        totalPublicMessages = o.optInt("total_public_messages", 0),
                        openReports = o.optInt("open_reports", 0),
                        onlineUsers = o.optInt("online_users", 0)
                    )
                )
            }
            is AdminResult.Unauthorized -> res
            is AdminResult.Failure -> res
        }
    }

    suspend fun adminFetchPublicFeed(
        adminToken: String,
        search: String
    ): AdminResult<AdminPublicMessagesResult> {
        val payload = JSONObject().apply {
            put("action", "chat_public_messages")
            put("search", search.trim())
        }
        return when (val res = callAdminEndpoint(adminToken, payload)) {
            is AdminResult.Success -> AdminResult.Success(
                AdminPublicMessagesResult(
                    messages = parseMessageArray(res.data.optJSONArray("messages") ?: JSONArray(), "public"),
                    typingUsers = parseTypingArray(res.data.optJSONArray("typing_users"))
                )
            )
            is AdminResult.Unauthorized -> res
            is AdminResult.Failure -> res
        }
    }

    suspend fun adminFetchPublicMessages(
        adminToken: String,
        search: String
    ): AdminResult<List<ChatMessage>> {
        return when (val res = adminFetchPublicFeed(adminToken, search)) {
            is AdminResult.Success -> AdminResult.Success(res.data.messages)
            is AdminResult.Unauthorized -> res
            is AdminResult.Failure -> res
        }
    }

    suspend fun adminSendPublicAnnouncement(
        adminToken: String,
        content: String,
        isAnnouncement: Boolean,
        isPinned: Boolean,
        replyToId: String? = null,
        forwardedFromSender: String? = null,
        attachment: PendingChatAttachment? = null
    ): AdminResult<ChatMessage> {
        val payload = JSONObject().apply {
            put("action", "chat_send_public_announcement")
            put("content", content.trim().take(2000))
            put("is_announcement", isAnnouncement)
            put("is_pinned", isPinned)
            if (!replyToId.isNullOrBlank()) put("reply_to_id", replyToId)
            if (!forwardedFromSender.isNullOrBlank()) put("forwarded_from_sender", forwardedFromSender.trim().take(40))
            if (attachment != null) {
                put("attachment", JSONObject().apply {
                    put("file_name", attachment.fileName)
                    put("mime_type", attachment.mimeType)
                    put("base64_data", attachment.base64Data)
                })
            }
        }
        return when (val res = callAdminEndpoint(adminToken, payload)) {
            is AdminResult.Success -> {
                val obj = res.data.optJSONObject("message")
                    ?: return AdminResult.Failure("Message was not returned.")
                AdminResult.Success(parseMessage(obj, "public"))
            }
            is AdminResult.Unauthorized -> res
            is AdminResult.Failure -> res
        }
    }

    suspend fun adminFetchPrivateConversations(
        adminToken: String,
        filter: AdminChatFilter,
        search: String
    ): AdminResult<List<ChatPrivateConversation>> {
        val payload = JSONObject().apply {
            put("action", "chat_private_conversations")
            put("filter", filter.apiValue)
            put("search", search.trim())
        }
        return when (val res = callAdminEndpoint(adminToken, payload)) {
            is AdminResult.Success -> {
                val arr = res.data.optJSONArray("conversations") ?: JSONArray()
                AdminResult.Success(buildList {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { add(parseConversation(it)) }
                    }
                })
            }
            is AdminResult.Unauthorized -> res
            is AdminResult.Failure -> res
        }
    }

    suspend fun adminFetchPrivateMessages(
        adminToken: String,
        conversationId: String
    ): AdminResult<PrivateConversationResult> {
        val payload = JSONObject().apply {
            put("action", "chat_private_messages")
            put("conversation_id", conversationId)
        }
        return when (val res = callAdminEndpoint(adminToken, payload)) {
            is AdminResult.Success -> {
                val conv = res.data.optJSONObject("conversation")?.let { parseConversation(it) }
                val msgs = parseMessageArray(res.data.optJSONArray("messages") ?: JSONArray(), "private")
                val typing = parseTypingArray(res.data.optJSONArray("typing_users"))
                AdminResult.Success(PrivateConversationResult(conv, msgs, typing))
            }
            is AdminResult.Unauthorized -> res
            is AdminResult.Failure -> res
        }
    }

    suspend fun adminReplyPrivate(
        adminToken: String,
        conversationId: String,
        content: String,
        replyToId: String? = null,
        forwardedFromSender: String? = null,
        attachment: PendingChatAttachment? = null
    ): AdminResult<ChatMessage> {
        val payload = JSONObject().apply {
            put("action", "chat_reply_private")
            put("conversation_id", conversationId)
            put("content", content.trim().take(2000))
            if (!replyToId.isNullOrBlank()) put("reply_to_id", replyToId)
            if (!forwardedFromSender.isNullOrBlank()) put("forwarded_from_sender", forwardedFromSender.trim().take(40))
            if (attachment != null) {
                put("attachment", JSONObject().apply {
                    put("file_name", attachment.fileName)
                    put("mime_type", attachment.mimeType)
                    put("base64_data", attachment.base64Data)
                })
            }
        }
        return when (val res = callAdminEndpoint(adminToken, payload)) {
            is AdminResult.Success -> {
                val obj = res.data.optJSONObject("message")
                    ?: return AdminResult.Failure("Reply was not returned.")
                AdminResult.Success(parseMessage(obj, "private"))
            }
            is AdminResult.Unauthorized -> res
            is AdminResult.Failure -> res
        }
    }

    suspend fun adminSetTyping(
        adminToken: String,
        scope: String,
        conversationId: String?,
        isTyping: Boolean
    ) {
        val payload = JSONObject().apply {
            put("action", "chat_set_typing")
            put("scope", scope)
            if (!conversationId.isNullOrBlank()) put("conversation_id", conversationId)
            put("is_typing", isTyping)
        }
        runCatching { callAdminEndpoint(adminToken, payload) }
    }

    suspend fun adminEditMessage(
        adminToken: String,
        scope: String,
        messageId: String,
        newContent: String
    ): AdminResult<ChatMessage> {
        val payload = JSONObject().apply {
            put("action", "chat_edit_message")
            put("scope", scope)
            put("message_id", messageId)
            put("content", newContent.trim().take(2000))
        }
        return when (val res = callAdminEndpoint(adminToken, payload)) {
            is AdminResult.Success -> {
                val obj = res.data.optJSONObject("message")
                    ?: return AdminResult.Failure("Edited message was not returned.")
                AdminResult.Success(parseMessage(obj, scope))
            }
            is AdminResult.Unauthorized -> res
            is AdminResult.Failure -> res
        }
    }

    suspend fun adminDeleteMessage(
        adminToken: String,
        scope: String,
        messageId: String
    ): AdminResult<Unit> {
        val payload = JSONObject().apply {
            put("action", "chat_delete_message")
            put("scope", scope)
            put("message_id", messageId)
        }
        return when (val res = callAdminEndpoint(adminToken, payload)) {
            is AdminResult.Success -> AdminResult.Success(Unit)
            is AdminResult.Unauthorized -> res
            is AdminResult.Failure -> res
        }
    }

    suspend fun adminTogglePinMessage(
        adminToken: String,
        scope: String,
        messageId: String,
        isPinned: Boolean
    ): AdminResult<Unit> {
        val payload = JSONObject().apply {
            put("action", "chat_toggle_pin_message")
            put("scope", scope)
            put("message_id", messageId)
            put("is_pinned", isPinned)
        }
        return when (val res = callAdminEndpoint(adminToken, payload)) {
            is AdminResult.Success -> AdminResult.Success(Unit)
            is AdminResult.Unauthorized -> res
            is AdminResult.Failure -> res
        }
    }

    suspend fun adminUpdateConversation(
        adminToken: String,
        conversationId: String,
        isPinned: Boolean? = null,
        status: String? = null
    ): AdminResult<ChatPrivateConversation> {
        val payload = JSONObject().apply {
            put("action", "chat_update_conversation")
            put("conversation_id", conversationId)
            if (isPinned != null) put("is_pinned", isPinned)
            if (status != null) put("status", status)
        }
        return when (val res = callAdminEndpoint(adminToken, payload)) {
            is AdminResult.Success -> {
                val obj = res.data.optJSONObject("conversation")
                    ?: return AdminResult.Failure("Updated conversation not returned.")
                AdminResult.Success(parseConversation(obj))
            }
            is AdminResult.Unauthorized -> res
            is AdminResult.Failure -> res
        }
    }

    suspend fun adminDeleteConversation(
        adminToken: String,
        conversationId: String
    ): AdminResult<Unit> {
        val payload = JSONObject().apply {
            put("action", "chat_delete_conversation")
            put("conversation_id", conversationId)
        }
        return when (val res = callAdminEndpoint(adminToken, payload)) {
            is AdminResult.Success -> AdminResult.Success(Unit)
            is AdminResult.Unauthorized -> res
            is AdminResult.Failure -> res
        }
    }

    suspend fun adminClearEligibleChats(adminToken: String, scope: String = "all"): AdminResult<Unit> {
        val payload = JSONObject().apply {
            put("action", "chat_clear_eligible")
            put("scope", scope)
        }
        return when (val res = callAdminEndpoint(adminToken, payload)) {
            is AdminResult.Success -> AdminResult.Success(Unit)
            is AdminResult.Unauthorized -> res
            is AdminResult.Failure -> res
        }
    }

    suspend fun adminFetchReports(adminToken: String): AdminResult<List<ChatReportItem>> {
        val payload = JSONObject().put("action", "chat_reports")
        return when (val res = callAdminEndpoint(adminToken, payload)) {
            is AdminResult.Success -> {
                val arr = res.data.optJSONArray("reports") ?: JSONArray()
                AdminResult.Success(buildList {
                    for (i in 0 until arr.length()) {
                        val r = arr.optJSONObject(i) ?: continue
                        add(
                            ChatReportItem(
                                id = r.optString("id", ""),
                                scope = r.optString("scope", "public"),
                                messageId = r.optString("message_id", ""),
                                reporterInstallationId = r.optString("reporter_installation_id", ""),
                                reason = r.optString("reason", ""),
                                status = r.optString("status", "open"),
                                createdAtIso = r.optString("created_at", "")
                            )
                        )
                    }
                })
            }
            is AdminResult.Unauthorized -> res
            is AdminResult.Failure -> res
        }
    }

    suspend fun adminResolveReport(
        adminToken: String,
        reportId: String,
        status: String,
        deleteMessage: Boolean = false,
        muteSender: Boolean = false
    ): AdminResult<Unit> {
        val payload = JSONObject().apply {
            put("action", "chat_resolve_report")
            put("report_id", reportId)
            put("status", status)
            put("delete_message", deleteMessage)
            put("mute_sender", muteSender)
        }
        return when (val res = callAdminEndpoint(adminToken, payload)) {
            is AdminResult.Success -> AdminResult.Success(Unit)
            is AdminResult.Unauthorized -> res
            is AdminResult.Failure -> res
        }
    }

    // =========================================================================
    // INTERNAL TRANSPORT, CACHE & OFFLINE OUTBOX HELPERS
    // =========================================================================

    private fun baseUserPayload(action: String): JSONObject {
        return JSONObject().apply {
            put("action", action)
            put("installation_id", getInstallationId())
            put("chat_token", getOrCreateChatToken())
            val savedName = getSavedDisplayName()
            if (savedName.isNotBlank()) {
                put("display_name", savedName)
            }
        }
    }

    private sealed interface TransportOutcome {
        data class Success(val data: JSONObject) : TransportOutcome
        data class Unauthorized(val message: String) : TransportOutcome
        data class RetryableFailure(val message: String) : TransportOutcome
        data class ClientFailure(val message: String) : TransportOutcome
    }

    private fun TransportOutcome.toAdminResult(): AdminResult<JSONObject> = when (this) {
        is TransportOutcome.Success -> AdminResult.Success(data)
        is TransportOutcome.Unauthorized -> AdminResult.Unauthorized(message)
        is TransportOutcome.RetryableFailure -> AdminResult.Failure(message)
        is TransportOutcome.ClientFailure -> AdminResult.Failure(message)
    }

    private suspend fun callChatEndpointRaw(payload: JSONObject): TransportOutcome {
        val key = publishableKeyProvider().trim()
        val url = chatEndpointProvider().trim()
        if (key.isBlank() || !url.startsWith("https://")) {
            return TransportOutcome.RetryableFailure("Chat service is currently unavailable. Please try again.")
        }
        return executeTransportRaw(url, key, bearerToken = null, payload = payload)
    }

    private suspend fun callChatEndpoint(payload: JSONObject): AdminResult<JSONObject> {
        return callChatEndpointRaw(payload).toAdminResult()
    }

    private suspend fun callAdminEndpoint(
        adminToken: String,
        payload: JSONObject
    ): AdminResult<JSONObject> {
        val key = publishableKeyProvider().trim()
        val url = adminEndpointProvider().trim()
        if (key.isBlank() || !url.startsWith("https://")) {
            return AdminResult.Failure("Unable to connect. Please try again.")
        }
        if (adminToken.isBlank()) {
            return AdminResult.Unauthorized("Admin session required.")
        }
        if (!payload.has("session_token")) {
            payload.put("session_token", adminToken)
        }
        return executeTransportRaw(url, key, bearerToken = adminToken, payload = payload).toAdminResult()
    }

    private suspend fun executeTransportRaw(
        url: String,
        publishableKey: String,
        bearerToken: String?,
        payload: JSONObject
    ): TransportOutcome {
        val http = runCatching {
            transport.post(url, publishableKey, bearerToken, payload.toString())
        }.getOrElse {
            return TransportOutcome.RetryableFailure("Unable to connect. Please try again.")
        }

        val parsed = runCatching { JSONObject(http.body) }.getOrNull()
        val errMsg = parsed?.optNullableString("error")
        if (http.statusCode == 401 || http.statusCode == 403) {
            return TransportOutcome.Unauthorized(errMsg ?: "Permission denied or session expired.")
        }
        if (!http.isSuccess || parsed == null || !parsed.optBoolean("ok", false)) {
            val msg = errMsg ?: "Server error (HTTP ${http.statusCode})"
            return if (http.statusCode == 408 || http.statusCode >= 500 || http.statusCode == 0) {
                TransportOutcome.RetryableFailure(msg)
            } else {
                TransportOutcome.ClientFailure(msg)
            }
        }
        return TransportOutcome.Success(parsed)
    }

    private suspend fun enqueueOutbox(payload: JSONObject, scope: String, preview: ChatMessage) =
        outboxMutex.withLock {
            val list = readOutbox().toMutableList()
            val clientId = payload.optString("client_message_id")
            if (list.none { it.optJSONObject("payload")?.optString("client_message_id") == clientId }) {
                list.add(
                    JSONObject().apply {
                        put("scope", scope)
                        put("payload", payload)
                        put("created_at", preview.createdAtIso)
                        put("expires_at", preview.expiresAtIso)
                        put("sender_name", preview.senderName)
                        put("content", preview.content)
                        preview.replyPreviewSender?.let { put("reply_preview_sender", it) }
                        preview.replyPreviewText?.let { put("reply_preview_text", it) }
                    }
                )
            }
            while (list.size > MAX_OUTBOX_ITEMS) list.removeAt(0)
            saveOutbox(list)
        }

    private fun readOutbox(): List<JSONObject> {
        val raw = prefs.getString(KEY_OFFLINE_OUTBOX, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { add(it) }
            }
        }.getOrDefault(emptyList())
    }

    private fun saveOutbox(items: List<JSONObject>) {
        val arr = JSONArray()
        items.forEach { arr.put(it) }
        prefs.edit().putString(KEY_OFFLINE_OUTBOX, arr.toString()).apply()
    }

    private fun readPendingMessagesForScope(scope: String): List<ChatMessage> {
        return readOutbox()
            .filter { it.optString("scope") == scope }
            .mapNotNull { wrapper ->
                val payload = wrapper.optJSONObject("payload") ?: return@mapNotNull null
                val cid = payload.optString("client_message_id")
                ChatMessage(
                    id = "pending-$cid",
                    clientMessageId = cid,
                    scope = scope,
                    senderInstallationId = getInstallationId(),
                    senderName = wrapper.optString("sender_name", getSavedDisplayName()),
                    senderRole = "user",
                    content = wrapper.optString("content", payload.optString("content", "")),
                    replyPreviewSender = wrapper.optNullableString("reply_preview_sender"),
                    replyPreviewText = wrapper.optNullableString("reply_preview_text"),
                    createdAtIso = wrapper.optString("created_at", ""),
                    expiresAtIso = wrapper.optNullableString("expires_at"),
                    isPendingOffline = true
                )
            }
    }

    private fun mergeWithPendingOffline(remote: List<ChatMessage>, scope: String): List<ChatMessage> {
        val remoteClientIds = remote.mapNotNull { it.clientMessageId }.toSet()
        val pending = readPendingMessagesForScope(scope)
            .filter { it.clientMessageId !in remoteClientIds }
        return remote + pending
    }

    private fun saveCachedMessages(key: String, arr: JSONArray) {
        prefs.edit().putString(key, arr.toString()).apply()
    }

    private fun readCachedMessages(key: String): List<ChatMessage> {
        val raw = prefs.getString(key, null) ?: return emptyList()
        val scope = if (key == KEY_CACHED_PRIVATE) "private" else "public"
        return runCatching {
            parseMessageArray(JSONArray(raw), scope)
        }.getOrDefault(emptyList())
    }

    private fun parseMessageArray(arr: JSONArray, scope: String): List<ChatMessage> {
        return buildList {
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { add(parseMessage(it, scope)) }
            }
        }
    }

    private fun parseMessage(obj: JSONObject, scope: String): ChatMessage {
        val attArr = obj.optJSONArray("attachments") ?: JSONArray()
        val atts = buildList {
            for (i in 0 until attArr.length()) {
                val a = attArr.optJSONObject(i) ?: continue
                add(
                    ChatAttachment(
                        id = a.optString("id", ""),
                        fileName = a.optString("file_name", "attachment"),
                        mimeType = a.optString("mime_type", "application/octet-stream"),
                        sizeBytes = a.optInt("size_bytes", 0),
                        signedUrl = a.optNullableString("signed_url")
                    )
                )
            }
        }
        return ChatMessage(
            id = obj.optString("id", ""),
            clientMessageId = obj.optNullableString("client_message_id"),
            scope = scope,
            conversationId = obj.optNullableString("conversation_id"),
            senderInstallationId = obj.optNullableString("sender_installation_id"),
            senderName = obj.optString("sender_name", "User"),
            senderRole = obj.optString("sender_role", "user"),
            content = obj.optString("content", ""),
            replyToId = obj.optNullableString("reply_to_id"),
            replyPreviewSender = obj.optNullableString("reply_preview_sender"),
            replyPreviewText = obj.optNullableString("reply_preview_text"),
            forwardedFromSender = obj.optNullableString("forwarded_from_sender"),
            readAtIso = obj.optNullableString("read_at"),
            isAnnouncement = obj.optBoolean("is_announcement", false),
            isPinned = obj.optBoolean("is_pinned", false),
            pinnedAtIso = obj.optNullableString("pinned_at"),
            isEdited = obj.optBoolean("is_edited", false),
            editedAtIso = obj.optNullableString("edited_at"),
            isDeleted = obj.optBoolean("is_deleted", false),
            deletedAtIso = obj.optNullableString("deleted_at"),
            createdAtIso = obj.optString("created_at", ""),
            expiresAtIso = obj.optNullableString("expires_at"),
            attachments = atts,
            isPendingOffline = false
        )
    }

    private fun parseTypingArray(arr: JSONArray?): List<ChatTypingUser> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val name = o.optString("display_name", "").trim()
                if (name.isNotEmpty()) {
                    add(
                        ChatTypingUser(
                            displayName = name,
                            isAdmin = o.optString("sender_role", "").equals("admin", ignoreCase = true)
                        )
                    )
                }
            }
        }
    }

    private fun parseConversation(obj: JSONObject): ChatPrivateConversation {
        return ChatPrivateConversation(
            id = obj.optString("id", ""),
            userInstallationId = obj.optString("user_installation_id", ""),
            userDisplayName = obj.optString("user_display_name", "User"),
            status = obj.optString("status", "open"),
            isPinned = obj.optBoolean("is_pinned", false),
            pinnedAtIso = obj.optNullableString("pinned_at"),
            unreadByUser = obj.optInt("unread_by_user", 0),
            unreadByAdmin = obj.optInt("unread_by_admin", 0),
            lastMessagePreview = obj.optNullableString("last_message_preview"),
            lastMessageAtIso = obj.optString("last_message_at", ""),
            createdAtIso = obj.optString("created_at", "")
        )
    }

    private fun JSONObject.optNullableString(key: String): String? {
        if (!has(key) || isNull(key)) return null
        val s = optString(key, "").trim()
        return if (s.isEmpty() || s.equals("null", ignoreCase = true)) null else s
    }

    private fun formatIsoUtc(epochMs: Long): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date(epochMs))
    }
}
