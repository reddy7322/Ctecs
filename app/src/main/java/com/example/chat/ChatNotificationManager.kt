package com.example.chat

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R

/**
 * Deduplicated, permission-aware Android notification manager for CTECS Chat.
 *
 * Guarantees:
 * - Safely checks POST_NOTIFICATIONS on Android 13+ before posting.
 * - Respects user notification preference toggle.
 * - Deduplicates by messageId so the same reply or announcement never fires twice.
 * - Tapping a notification deep-links directly into the relevant Chat section or Admin Chat.
 */
class ChatNotificationManager(private val context: Context) {

    companion object {
        const val CHANNEL_ID = "ctecs_chat_notifications"
        private const val CHANNEL_NAME = "CTECS Chat Messages"
        private const val PREFS_NAME = "ctecs_chat_notifications_prefs"
        private const val KEY_NOTIFIED_IDS = "notified_message_ids"
        private const val KEY_ENABLED = "chat_notifications_enabled"
        private const val MAX_TRACKED_IDS = 120

        const val EXTRA_CHAT_OPEN_SECTION = "ctecs_chat_open_section"
        const val SECTION_PUBLIC = "public"
        const val SECTION_PRIVATE = "private"
        const val SECTION_ADMIN_CHAT = "admin_chat"
    }

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isEnabled(): Boolean = prefs.getBoolean(KEY_ENABLED, true)

    fun setEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun hasNotificationPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    CHANNEL_NAME,
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Notifications for CTECS Private Admin replies and Chat updates"
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    fun notifyPrivateAdminReply(
        messageId: String,
        messagePreview: String,
        unreadCount: Int
    ): Boolean {
        return postDeduplicatedNotification(
            dedupKey = "user_priv_$messageId",
            notificationId = 8101,
            title = if (unreadCount > 1) "Admin replied ($unreadCount unread)" else "Admin replied",
            body = messagePreview.take(140),
            targetSection = SECTION_PRIVATE
        )
    }

    fun notifyAdminNewChatActivity(
        dedupKey: String,
        title: String,
        body: String
    ): Boolean {
        return postDeduplicatedNotification(
            dedupKey = "admin_$dedupKey",
            notificationId = 8102,
            title = title,
            body = body.take(140),
            targetSection = SECTION_ADMIN_CHAT
        )
    }

    fun hasAlreadyNotified(dedupKey: String): Boolean {
        val existing = prefs.getStringSet(KEY_NOTIFIED_IDS, emptySet()).orEmpty()
        return existing.contains(dedupKey)
    }

    private fun postDeduplicatedNotification(
        dedupKey: String,
        notificationId: Int,
        title: String,
        body: String,
        targetSection: String
    ): Boolean {
        if (!isEnabled() || !hasNotificationPermission()) return false
        if (dedupKey.isBlank() || hasAlreadyNotified(dedupKey)) return false

        ensureChannel()

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_CHAT_OPEN_SECTION, targetSection)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            notificationId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        return runCatching {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
            recordNotifiedKey(dedupKey)
            true
        }.getOrDefault(false)
    }

    private fun recordNotifiedKey(key: String) {
        val current = prefs.getStringSet(KEY_NOTIFIED_IDS, emptySet()).orEmpty().toMutableSet()
        current.add(key)
        val trimmed = if (current.size > MAX_TRACKED_IDS) {
            current.toList().takeLast(MAX_TRACKED_IDS).toSet()
        } else {
            current
        }
        prefs.edit().putStringSet(KEY_NOTIFIED_IDS, trimmed).apply()
    }
}
