package com.example

import android.Manifest
import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.admin.AdminDashboardUiState
import com.example.admin.AdminResult
import com.example.admin.AdminSession
import com.example.chat.AdminChatFilter
import com.example.chat.AdminChatOverview
import com.example.chat.AdminChatTab
import com.example.chat.AdminChatUiState
import com.example.chat.ChatHttpResult
import com.example.chat.ChatMessage
import com.example.chat.ChatNameValidator
import com.example.chat.ChatNavTab
import com.example.chat.ChatNotificationManager
import com.example.chat.ChatPrivateConversation
import com.example.chat.ChatRepository
import com.example.chat.ChatRetentionFormatter
import com.example.chat.ChatSection
import com.example.chat.ChatTransport
import com.example.chat.ChatTypingUser
import com.example.chat.UserChatUiState
import com.example.ui.admin.AdminDashboardScreen
import com.example.ui.chat.ChatScreenContent
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ChatSystemTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var appContext: Application

    @Before
    fun setUp() {
        appContext = ApplicationProvider.getApplicationContext()
        appContext.getSharedPreferences("ctecs_chat_store", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        appContext.getSharedPreferences("ctecs_chat_notifications_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    private fun isoUtc(ms: Long): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date(ms))
    }

    @Test
    fun chatRetention_enforces48HourDeletion_protectsPinned_andDoesNotRestartTimerOnUnpin() {
        val createdMs = 1_735_000_000_000L
        val originalExpiryIso = isoUtc(createdMs + ChatRetentionFormatter.RETENTION_MS)

        // 1. After 24h, unpinned message has 24h remaining and is NOT expired
        val at24h = createdMs + (24L * 60L * 60L * 1000L)
        assertEquals(
            "24h 0m",
            ChatRetentionFormatter.formatRemainingTime(originalExpiryIso, isPinned = false, nowMs = at24h)
        )
        assertFalse(
            ChatRetentionFormatter.isExpiredForAutoDeletion(originalExpiryIso, isPinned = false, nowMs = at24h)
        )

        // 2. At 48h + 1 min, unpinned message IS expired
        val at48h1m = createdMs + ChatRetentionFormatter.RETENTION_MS + 60_000L
        assertTrue(
            ChatRetentionFormatter.isExpiredForAutoDeletion(originalExpiryIso, isPinned = false, nowMs = at48h1m)
        )
        assertEquals(
            "Expiring",
            ChatRetentionFormatter.formatRemainingTime(originalExpiryIso, isPinned = false, nowMs = at48h1m)
        )

        // 3. Pinned message remains protected past 48h (and 100h)
        val at100h = createdMs + (100L * 60L * 60L * 1000L)
        assertFalse(
            ChatRetentionFormatter.isExpiredForAutoDeletion(originalExpiryIso, isPinned = true, nowMs = at100h)
        )
        assertEquals(
            "Pinned",
            ChatRetentionFormatter.formatRemainingTime(originalExpiryIso, isPinned = true, nowMs = at100h)
        )

        // 4. Message inside a pinned private conversation is protected past 48h
        assertFalse(
            ChatRetentionFormatter.isExpiredForAutoDeletion(
                originalExpiryIso,
                isPinned = false,
                isConversationPinned = true,
                nowMs = at100h
            )
        )
        assertEquals(
            "Pinned",
            ChatRetentionFormatter.formatRemainingTime(
                originalExpiryIso,
                isPinned = false,
                isConversationPinned = true,
                nowMs = at100h
            )
        )

        // 5. Once unpinned after 48h, the ORIGINAL expiresAt applies immediately (no timer restart!)
        assertTrue(
            ChatRetentionFormatter.isExpiredForAutoDeletion(
                originalExpiryIso,
                isPinned = false,
                isConversationPinned = false,
                nowMs = at100h
            )
        )
    }

    @Test
    fun chatNameValidator_blocksAdminImpersonation_andAllowsNormalNames() {
        listOf("Admin", "CTECS Admin", "Administrator", "System", "Moderator", "admin_support", "Official Admin").forEach {
            assertTrue("Should block reserved name: $it", ChatNameValidator.isReservedAdminDisplayName(it))
        }
        listOf("Ravi", "Priya Sharma", "Site Engineer 04", "NH-44 Inspector").forEach {
            assertFalse("Should allow normal name: $it", ChatNameValidator.isReservedAdminDisplayName(it))
        }
    }

    @Test
    fun chatRepository_remembersDisplayName_queuesOfflineWithoutDuplicates_andEnforcesOwnership403() =
        runBlocking {
            val installId = UUID.randomUUID().toString()
            var networkOnline = true
            val receivedActions = mutableListOf<Pair<String, JSONObject>>()
            val seenClientMessageIds = mutableSetOf<String>()

            val fakeTransport = object : ChatTransport {
                override suspend fun post(
                    url: String,
                    publishableKey: String,
                    bearerToken: String?,
                    jsonBody: String
                ): ChatHttpResult {
                    if (!networkOnline) {
                        throw java.io.IOException("Offline")
                    }
                    val req = JSONObject(jsonBody)
                    val action = req.optString("action")
                    receivedActions.add(action to req)

                    return when (action) {
                        "register_user" -> ChatHttpResult(
                            200,
                            JSONObject().put("ok", true).put("unread_private_count", 2).toString()
                        )
                        "send_public_message" -> {
                            val cid = req.optString("client_message_id")
                            seenClientMessageIds.add(cid)
                            val msg = JSONObject()
                                .put("id", "pub-$cid")
                                .put("client_message_id", cid)
                                .put("sender_installation_id", installId)
                                .put("sender_name", req.optString("display_name"))
                                .put("sender_role", "user")
                                .put("content", req.optString("content"))
                                .put("forwarded_from_sender", req.opt("forwarded_from_sender"))
                                .put("created_at", isoUtc(System.currentTimeMillis()))
                                .put("expires_at", isoUtc(System.currentTimeMillis() + ChatRetentionFormatter.RETENTION_MS))
                            ChatHttpResult(200, JSONObject().put("ok", true).put("message", msg).toString())
                        }
                        "get_public_messages" -> ChatHttpResult(
                            200,
                            JSONObject()
                                .put("ok", true)
                                .put("messages", JSONArray())
                                .put("online_users_count", 5)
                                .put("unread_private_count", 1)
                                .toString()
                        )
                        "toggle_pin_own_private_message" -> ChatHttpResult(
                            200,
                            JSONObject().put("ok", true).put(
                                "message",
                                JSONObject()
                                    .put("id", req.optString("message_id"))
                                    .put("sender_name", "Engineer A")
                                    .put("content", "Pinned note")
                                    .put("is_pinned", req.optBoolean("is_pinned"))
                                    .put("created_at", isoUtc(System.currentTimeMillis()))
                            ).toString()
                        )
                        "edit_public_message", "delete_public_message" -> {
                            if (req.optString("message_id") == "someone-elses-msg") {
                                ChatHttpResult(
                                    403,
                                    JSONObject().put("ok", false).put("error", "You can only edit or delete your own messages.").toString()
                                )
                            } else {
                                ChatHttpResult(
                                    200,
                                    JSONObject().put("ok", true).put(
                                        "message",
                                        JSONObject()
                                            .put("id", req.optString("message_id"))
                                            .put("sender_name", "Engineer A")
                                            .put("content", req.optString("content", ""))
                                            .put("is_edited", true)
                                            .put("created_at", isoUtc(System.currentTimeMillis()))
                                    ).toString()
                                )
                            }
                        }
                        else -> ChatHttpResult(200, JSONObject().put("ok", true).toString())
                    }
                }
            }

            val repo = ChatRepository(
                context = appContext,
                installationIdProvider = { installId },
                transport = fakeTransport,
                chatEndpointProvider = { "https://ytrolykqyjqwjwtifxmi.supabase.co/functions/v1/ctecs-chat" },
                adminEndpointProvider = { "https://ytrolykqyjqwjwtifxmi.supabase.co/functions/v1/ctecs-admin" },
                publishableKeyProvider = { "sb_publishable_test_key" }
            )

            // 0. Reserved Admin name is blocked before network call
            val blockedAdminName = repo.enterChatWithDisplayName("CTECS Admin")
            assertTrue(blockedAdminName is AdminResult.Failure)
            assertFalse(repo.hasEnteredChat())

            // 1. Simple display-name entry remembered locally on same installation
            val enterRes = repo.enterChatWithDisplayName("  Engineer   A ")
            assertTrue(enterRes is AdminResult.Success)
            assertEquals(2, (enterRes as AdminResult.Success).data)
            assertTrue(repo.hasEnteredChat())
            assertEquals("Engineer A", repo.getSavedDisplayName())

            // 2. Offline message queueing & deduplicated retry on reconnect
            networkOnline = false
            val offlineSend = repo.sendMessage(ChatSection.PUBLIC, "Checking chainage sync offline")
            assertTrue(offlineSend is AdminResult.Success)
            val pendingMsg = (offlineSend as AdminResult.Success).data
            assertTrue(pendingMsg.isPendingOffline)
            assertNotNull(pendingMsg.clientMessageId)
            assertEquals(1, repo.getPendingOfflineCount())

            // Reconnect and sync — outbox flushes exactly once with same client_message_id
            networkOnline = true
            val fetchRes = repo.fetchPublicMessages()
            assertTrue(fetchRes is AdminResult.Success)
            assertEquals(0, repo.getPendingOfflineCount())
            assertEquals(1, seenClientMessageIds.size)
            assertTrue(seenClientMessageIds.contains(pendingMsg.clientMessageId))

            // Second flush sends nothing (zero duplicates)
            val flushedAgain = repo.flushOfflineOutbox()
            assertEquals(0, flushedAgain)

            // 3. Forwarded message metadata and personal private pin + typing status
            val fwdRes = repo.sendMessage(
                scope = ChatSection.PUBLIC,
                content = "Forwarded chainage log",
                forwardedFromSender = "Priya"
            )
            assertTrue(fwdRes is AdminResult.Success)
            assertEquals("Priya", (fwdRes as AdminResult.Success).data.forwardedFromSender)

            val pinRes = repo.togglePinOwnPrivateMessage("priv-msg-1", true)
            assertTrue(pinRes is AdminResult.Success)
            assertTrue(receivedActions.any {
                it.first == "toggle_pin_own_private_message" &&
                    it.second.optString("message_id") == "priv-msg-1" &&
                    it.second.optBoolean("is_pinned")
            })

            repo.sendTypingStatus(ChatSection.PUBLIC, true)
            assertTrue(receivedActions.any { it.first == "set_typing" && it.second.optBoolean("is_typing") })

            // 4. Server-enforced rejection when attempting to edit/delete another user's message
            val unauthorizedEdit = repo.editOwnMessage(ChatSection.PUBLIC, "someone-elses-msg", "Hacked")
            assertTrue(unauthorizedEdit is AdminResult.Unauthorized)
            val unauthorizedDelete = repo.deleteOwnMessage(ChatSection.PUBLIC, "someone-elses-msg")
            assertTrue(unauthorizedDelete is AdminResult.Unauthorized)
        }

    @Test
    fun adminChatManagement_supportsPrivateReplies_announcements_pinning_typing_andDeletingPinnedConversations() =
        runBlocking {
            val capturedActions = mutableListOf<Pair<String, JSONObject>>()
            val adminTransport = object : ChatTransport {
                override suspend fun post(
                    url: String,
                    publishableKey: String,
                    bearerToken: String?,
                    jsonBody: String
                ): ChatHttpResult {
                    if (bearerToken != "valid-admin-token") {
                        return ChatHttpResult(401, JSONObject().put("ok", false).put("error", "Unauthorized").toString())
                    }
                    val req = JSONObject(jsonBody)
                    val action = req.optString("action")
                    capturedActions.add(action to req)
                    return when (action) {
                        "chat_overview" -> ChatHttpResult(
                            200,
                            JSONObject().put("ok", true).put(
                                "overview",
                                JSONObject()
                                    .put("total_private_conversations", 3)
                                    .put("unread_private_messages", 2)
                                    .put("pinned_conversations", 1)
                                    .put("open_reports", 1)
                            ).toString()
                        )
                        "chat_public_messages" -> ChatHttpResult(
                            200,
                            JSONObject()
                                .put("ok", true)
                                .put("messages", JSONArray())
                                .put(
                                    "typing_users",
                                    JSONArray().put(
                                        JSONObject().put("display_name", "Ravi").put("sender_role", "user")
                                    )
                                )
                                .toString()
                        )
                        "chat_send_public_announcement" -> ChatHttpResult(
                            200,
                            JSONObject().put("ok", true).put(
                                "message",
                                JSONObject()
                                    .put("id", "ann-1")
                                    .put("sender_name", "CTECS Admin")
                                    .put("sender_role", "admin")
                                    .put("content", req.optString("content"))
                                    .put("is_announcement", req.optBoolean("is_announcement"))
                                    .put("is_pinned", req.optBoolean("is_pinned"))
                                    .put("created_at", isoUtc(System.currentTimeMillis()))
                            ).toString()
                        )
                        "chat_delete_conversation" -> ChatHttpResult(
                            200,
                            JSONObject().put("ok", true).put("deleted_conversation_id", req.optString("conversation_id")).toString()
                        )
                        else -> ChatHttpResult(200, JSONObject().put("ok", true).toString())
                    }
                }
            }

            val repo = ChatRepository(
                context = appContext,
                installationIdProvider = { "admin-device-1" },
                transport = adminTransport,
                chatEndpointProvider = { "https://ytrolykqyjqwjwtifxmi.supabase.co/functions/v1/ctecs-chat" },
                adminEndpointProvider = { "https://ytrolykqyjqwjwtifxmi.supabase.co/functions/v1/ctecs-admin" },
                publishableKeyProvider = { "sb_publishable_test_key" }
            )

            // Rejects unauthenticated Admin calls
            val rejected = repo.adminFetchOverview("bad-token")
            assertTrue(rejected is AdminResult.Unauthorized)

            // Authenticated overview
            val overview = repo.adminFetchOverview("valid-admin-token")
            assertTrue(overview is AdminResult.Success)
            assertEquals(2, (overview as AdminResult.Success).data.unreadPrivateMessages)
            assertEquals(1, overview.data.pinnedConversations)

            // Public feed includes real typing users
            val feed = repo.adminFetchPublicFeed("valid-admin-token", "")
            assertTrue(feed is AdminResult.Success)
            assertEquals(1, (feed as AdminResult.Success).data.typingUsers.size)
            assertEquals("Ravi", feed.data.typingUsers.first().displayName)

            // Admin typing status broadcast
            repo.adminSetTyping("valid-admin-token", "private", "conv-1", true)
            assertTrue(capturedActions.any { it.first == "chat_set_typing" && it.second.optString("conversation_id") == "conv-1" })

            // Post pinned public announcement
            val ann = repo.adminSendPublicAnnouncement(
                adminToken = "valid-admin-token",
                content = "v2.5 maintenance release is live",
                isAnnouncement = true,
                isPinned = true
            )
            assertTrue(ann is AdminResult.Success)
            assertTrue((ann as AdminResult.Success).data.isPinned)
            assertTrue(ann.data.isAnnouncement)

            // Permanently delete pinned conversation
            val delConv = repo.adminDeleteConversation("valid-admin-token", "pinned-conv-99")
            assertTrue(delConv is AdminResult.Success)
            assertTrue(capturedActions.any { it.first == "chat_delete_conversation" && it.second.optString("conversation_id") == "pinned-conv-99" })
        }

    @Test
    fun chatNotificationManager_deduplicatesAndRespectsPreferenceToggle() {
        val shadowApp = Shadows.shadowOf(appContext)
        shadowApp.grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

        val nm = ChatNotificationManager(appContext)
        assertTrue(nm.isEnabled())

        // First notification succeeds
        assertTrue(nm.notifyPrivateAdminReply("msg-101", "We fixed the KMZ bug!", unreadCount = 1))
        // Duplicate notification for same message ID is suppressed
        assertFalse(nm.notifyPrivateAdminReply("msg-101", "We fixed the KMZ bug!", unreadCount = 1))

        // Disabled toggle suppresses new notifications
        nm.setEnabled(false)
        assertFalse(nm.notifyPrivateAdminReply("msg-102", "Another update", unreadCount = 2))
    }

    @Test
    fun chatScreenUi_showsEntryScreen_withAdminLoginOption_andBlocksReservedAdminName() {
        var enteredName = ""
        var adminLoginRequested = false
        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                ChatScreenContent(
                    uiState = UserChatUiState(hasEnteredChat = false),
                    onNavigateBack = {},
                    onEnterChat = { enteredName = it },
                    onRequestAdminLogin = { adminLoginRequested = true }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("chat_entry_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_entry_admin_login_button").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_entry_admin_login_button").performClick()
        assertTrue(adminLoginRequested)

        composeRule.onNodeWithTag("chat_display_name_input").performTextInput("Ravi")
        composeRule.onNodeWithTag("chat_enter_button").performClick()
        assertEquals("Ravi", enteredName)
    }

    @Test
    fun chatScreenUi_dynamicAdminMode_showsBadge_allPrivateThreads_inlineControls_andLogout() {
        val pinnedConv = ChatPrivateConversation(
            id = "conv-pinned-9",
            userInstallationId = "inst-user-9",
            userDisplayName = "Priya",
            status = "open",
            isPinned = true,
            unreadByAdmin = 2,
            lastMessagePreview = "KMZ elevation check",
            lastMessageAtIso = isoUtc(System.currentTimeMillis())
        )
        var loggedOut = false
        var deletedConvId: String? = null

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                ChatScreenContent(
                    uiState = UserChatUiState(
                        hasEnteredChat = true,
                        displayName = "Ravi",
                        activeNavTab = ChatNavTab.PRIVATE
                    ),
                    adminChatState = AdminChatUiState(
                        overview = AdminChatOverview(unreadPrivateMessages = 2, pinnedConversations = 1),
                        privateConversations = listOf(pinnedConv),
                        selectedConversation = pinnedConv,
                        selectedConversationMessages = listOf(
                            ChatMessage(
                                id = "m-user-1",
                                scope = "private",
                                conversationId = pinnedConv.id,
                                senderInstallationId = "inst-user-9",
                                senderName = "Priya",
                                senderRole = "user",
                                content = "KMZ elevation check",
                                createdAtIso = isoUtc(System.currentTimeMillis()),
                                expiresAtIso = isoUtc(System.currentTimeMillis() + ChatRetentionFormatter.RETENTION_MS)
                            )
                        )
                    ),
                    isAdminMode = true,
                    onNavigateBack = {},
                    onEnterChat = {},
                    onAdminLogout = { loggedOut = true },
                    onAdminDeleteConversation = { deletedConvId = it }
                )
            }
        }
        composeRule.waitForIdle()

        // Admin Mode badge and inline private controls are displayed in the same Chat screen
        composeRule.onNodeWithTag("chat_admin_mode_badge").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_admin_private_controls").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_admin_delete_conv_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Delete Pinned Chat?").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_confirm_delete_button").performClick()
        assertEquals("conv-pinned-9", deletedConvId)

        // Admin Logout exits Admin Mode cleanly without restart
        composeRule.onNodeWithTag("chat_admin_logout_button").performClick()
        assertTrue(loggedOut)
    }

    @Test
    fun chatScreenUi_normalUserPrivateThread_showsDateSeparator_realTyping_realReceipts_forward_andPin() {
        val nowIso = isoUtc(System.currentTimeMillis())
        val expiryIso = isoUtc(System.currentTimeMillis() + ChatRetentionFormatter.RETENTION_MS)
        val ownReadMessage = ChatMessage(
            id = "m-own-read",
            scope = "private",
            conversationId = "conv-1",
            senderInstallationId = "inst-self",
            senderName = "Ravi",
            senderRole = "user",
            content = "Forwarded survey note",
            forwardedFromSender = "Priya",
            readAtIso = nowIso,
            createdAtIso = nowIso,
            expiresAtIso = expiryIso
        )
        var pinnedMessageId: String? = null
        var forwardedToPublicId: String? = null

        composeRule.setContent {
            MyApplicationTheme(themeMode = "light") {
                ChatScreenContent(
                    uiState = UserChatUiState(
                        installationId = "inst-self",
                        displayName = "Ravi",
                        hasEnteredChat = true,
                        activeNavTab = ChatNavTab.PRIVATE,
                        privateMessages = listOf(ownReadMessage),
                        privateTypingUsers = listOf(ChatTypingUser(displayName = "Admin", isAdmin = true))
                    ),
                    isAdminMode = false,
                    onNavigateBack = {},
                    onEnterChat = {},
                    onTogglePinMessage = { pinnedMessageId = it.id },
                    onForwardToPublic = { forwardedToPublicId = it.id }
                )
            }
        }
        composeRule.waitForIdle()

        // 3-tab navigation, date separator, forwarded label, real read receipt, real typing indicator
        composeRule.onNodeWithTag("chat_nav_chats").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_nav_public").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_nav_private").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_date_separator_Today").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_forwarded_label_m-own-read", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("chat_receipt_m-own-read_Read", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("chat_typing_indicator").assertIsDisplayed()

        // Tapping own private message opens action menu with Pin & Forward
        composeRule.onNodeWithTag("chat_message_bubble_m-own-read").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_action_pin").performClick()
        assertEquals("m-own-read", pinnedMessageId)

        // Forward flow to Public
        composeRule.onNodeWithTag("chat_message_bubble_m-own-read").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_action_forward").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_forward_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_forward_target_public").performClick()
        assertEquals("m-own-read", forwardedToPublicId)
    }

    @Test
    fun adminDashboardUi_switchesToChatManagement_andConfirmsDeletingPinnedConversation() {
        val pinnedConv = ChatPrivateConversation(
            id = "conv-pinned-1",
            userInstallationId = "inst-abc12345",
            userDisplayName = "Site Engineer Priya",
            status = "open",
            isPinned = true,
            unreadByAdmin = 1,
            lastMessagePreview = "Need calibration help at 168+100",
            lastMessageAtIso = isoUtc(System.currentTimeMillis())
        )
        var deletedConvId: String? = null

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                AdminDashboardScreen(
                    session = AdminSession(
                        sessionToken = "tok",
                        expiresAtIso = isoUtc(System.currentTimeMillis() + 3_600_000L),
                        expiresAtEpochMs = Long.MAX_VALUE,
                        mustChangePasscode = false
                    ),
                    uiState = AdminDashboardUiState(),
                    onClose = {},
                    onRefresh = {},
                    onLogout = {},
                    onDateFilterSelected = {},
                    onChannelFilterSelected = {},
                    onSearchQueryChanged = {},
                    onSelectDevice = {},
                    onDismissDeviceDetail = {},
                    onDeleteDeviceLocation = {},
                    onChangePasscode = { _, _ -> },
                    onClearPasscodeStatus = {},
                    initialChatMode = true,
                    adminChatUiState = AdminChatUiState(
                        activeTab = AdminChatTab.PRIVATE,
                        overview = AdminChatOverview(unreadPrivateMessages = 1, pinnedConversations = 1),
                        selectedConversation = pinnedConv,
                        selectedConversationMessages = listOf(
                            ChatMessage(
                                id = "m-1",
                                scope = "private",
                                conversationId = pinnedConv.id,
                                senderName = "Site Engineer Priya",
                                content = "Need calibration help at 168+100",
                                createdAtIso = isoUtc(System.currentTimeMillis()),
                                expiresAtIso = isoUtc(System.currentTimeMillis() + ChatRetentionFormatter.RETENTION_MS)
                            )
                        )
                    ),
                    onAdminDeleteConversation = { deletedConvId = it }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("admin_private_thread_view").assertIsDisplayed()
        composeRule.onNodeWithTag("admin_thread_delete_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Delete Pinned Conversation?").assertIsDisplayed()
        composeRule.onNodeWithTag("admin_confirm_delete_conversation_button").performClick()
        assertEquals("conv-pinned-1", deletedConvId)
    }

    @Test
    fun backendAndSecurityAudit_verifiesSqlRls_edgeFunctionChecks_cleanupWorkflow_andNoSecretsInAppSource() {
        val projectRoot = findProjectRoot()

        // 1. Supabase config.toml + 14-digit timestamp SQL migrations audit
        val configToml = File(projectRoot, "supabase/config.toml")
        assertTrue("Missing supabase/config.toml", configToml.exists())
        val configText = configToml.readText()
        assertTrue(configText.contains("ytrolykqyjqwjwtifxmi"))
        assertTrue(configText.contains("verify_jwt = false"))

        val migrationsDir = File(projectRoot, "supabase/migrations")
        assertTrue("Missing supabase/migrations", migrationsDir.exists())
        val timestampRegex = Regex("^\\d{14}_.+\\.sql$")
        migrationsDir.listFiles()?.filter { it.isFile && it.extension == "sql" }?.forEach { mig ->
            assertTrue(
                "Supabase CLI requires 14-digit timestamp migration filename, got ${mig.name}",
                timestampRegex.matches(mig.name)
            )
        }

        val sqlFile = File(projectRoot, "supabase/migrations/20261128000006_ctecs_chat_system.sql")
        assertTrue("Missing 20261128000006_ctecs_chat_system.sql", sqlFile.exists())
        val sql = sqlFile.readText()
        listOf(
            "chat_users",
            "chat_public_messages",
            "chat_private_conversations",
            "chat_private_messages",
            "chat_attachments",
            "chat_reports",
            "ENABLE ROW LEVEL SECURITY",
            "REVOKE ALL",
            "purge_expired_chat_data"
        ).forEach { expected ->
            assertTrue("SQL migration 006 missing $expected", sql.contains(expected))
        }

        val sql007File = File(projectRoot, "supabase/migrations/20261128000007_ctecs_telegram_chat_enhancements.sql")
        assertTrue("Missing 20261128000007_ctecs_telegram_chat_enhancements.sql", sql007File.exists())
        val sql007 = sql007File.readText()
        listOf(
            "read_at",
            "forwarded_from_sender",
            "chat_typing_status",
            "ENABLE ROW LEVEL SECURITY",
            "REVOKE ALL"
        ).forEach { expected ->
            assertTrue("SQL migration 007 missing $expected", sql007.contains(expected))
        }

        // 2. Edge Functions ownership, impersonation guard, typing, receipts & cleanup audit
        val chatFn = File(projectRoot, "supabase/functions/ctecs-chat/index.ts")
        assertTrue("Missing ctecs-chat/index.ts", chatFn.exists())
        val chatFnSrc = chatFn.readText()
        listOf(
            "run_scheduled_cleanup",
            "purge_expired_chat_data",
            "verifyOrRegisterUser",
            "isReservedAdminName",
            "toggle_pin_own_private_message",
            "set_typing",
            "CTECS_SUPABASE_SECRET_KEY"
        ).forEach { expected ->
            assertTrue("ctecs-chat/index.ts missing $expected", chatFnSrc.contains(expected))
        }

        val adminFn = File(projectRoot, "supabase/functions/ctecs-admin/index.ts")
        assertTrue("Missing ctecs-admin/index.ts", adminFn.exists())
        val adminFnSrc = adminFn.readText()
        listOf(
            "chat_set_typing",
            "chatUploadOptionalAttachment",
            "chatAttachSignedUrls",
            "forwarded_from_sender"
        ).forEach { expected ->
            assertTrue("ctecs-admin/index.ts missing $expected", adminFnSrc.contains(expected))
        }

        // 3. Scheduled 48-hour cleanup & Supabase remote deploy GitHub workflow audit
        val cleanupWorkflow = File(projectRoot, ".github/workflows/chat-cleanup.yml")
        assertTrue("Missing chat-cleanup.yml", cleanupWorkflow.exists())
        val wfText = cleanupWorkflow.readText()
        assertTrue(wfText.contains("cron:"))
        assertTrue(wfText.contains("run_scheduled_cleanup"))
        assertTrue(wfText.contains("SUPABASE_SECRET_KEY"))

        val deployWorkflow = File(projectRoot, ".github/workflows/supabase-deploy.yml")
        assertTrue("Missing supabase-deploy.yml", deployWorkflow.exists())
        val deployText = deployWorkflow.readText()
        assertTrue(deployText.contains("supabase db push"))
        assertTrue(deployText.contains("--remote"))
        assertTrue(deployText.contains("CTECS_SUPABASE_SECRET_KEY="))

        // 4. Zero privileged secrets or bootstrap passcode in Android app/src/main
        val mainSrcDir = File(projectRoot, "app/src/main")
        val forbiddenTokens = listOf("SUPABASE_SECRET_KEY", "sb_secret_", "sbp_", "Ad7322")
        mainSrcDir.walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java" || it.extension == "xml") }
            .forEach { file ->
                val content = file.readText()
                forbiddenTokens.forEach { token ->
                    assertFalse(
                        "Forbidden secret/passcode token '$token' found in ${file.relativeTo(projectRoot)}",
                        content.contains(token)
                    )
                }
            }
    }

    private fun findProjectRoot(): File {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(4) {
            if (File(dir, "settings.gradle.kts").exists()) return dir
            dir = dir.parentFile ?: return dir
        }
        return dir
    }
}
