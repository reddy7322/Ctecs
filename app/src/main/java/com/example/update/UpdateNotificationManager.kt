package com.example.update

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
 * Manages Android device notifications for in-app CTECS Stable and Beta updates.
 *
 * Guarantees:
 * - Dynamically labels Stable vs Beta updates from [AppReleaseInfo.channel] and [AppReleaseInfo.tagName].
 * - Never exposes raw GitHub URLs in notification titles or messages.
 * - Provides direct "Update Now" and "Later" actions.
 * - Prevents duplicate notifications for the same release tag/version.
 * - Checks Android 13+ POST_NOTIFICATIONS permission safely without crashing.
 */
class UpdateNotificationManager(private val context: Context) {

    companion object {
        const val CHANNEL_ID = "ctecs_app_updates"
        const val CHANNEL_NAME = "CTECS App Updates"
        const val CHANNEL_DESCRIPTION = "Alerts when a new Stable or Beta CTECS update is available"
        const val NOTIFICATION_ID = 4401

        const val ACTION_UPDATE_NOW = "com.example.action.CTECS_UPDATE_NOW"
        const val ACTION_UPDATE_LATER = "com.example.action.CTECS_UPDATE_LATER"
        const val EXTRA_UPDATE_ACTION = "ctecs_update_action"
        const val EXTRA_UPDATE_TAG = "ctecs_update_tag"
        const val EXTRA_UPDATE_CHANNEL = "ctecs_update_channel"

        private const val PREFS_NAME = "ctecs_update_notifications"
        private const val KEY_LAST_NOTIFIED_TAG = "last_notified_tag"
        private const val KEY_DISMISSED_TAG = "dismissed_tag"

        fun isBetaRelease(releaseInfo: AppReleaseInfo): Boolean {
            return releaseInfo.isBeta ||
                releaseInfo.channel.equals("beta", ignoreCase = true) ||
                releaseInfo.tagName.contains("beta", ignoreCase = true) ||
                releaseInfo.versionName.contains("beta", ignoreCase = true)
        }

        fun resolveChannelLabel(releaseInfo: AppReleaseInfo): String {
            return if (isBetaRelease(releaseInfo)) "Beta" else "Stable"
        }

        fun formatNotificationTitle(releaseInfo: AppReleaseInfo): String {
            val channelLabel = resolveChannelLabel(releaseInfo)
            val cleanTag = releaseInfo.tagName.trim().ifBlank { "v${releaseInfo.versionName}" }
            return "CTECS $channelLabel Update $cleanTag"
        }

        fun formatNotificationBody(releaseInfo: AppReleaseInfo): String {
            return ReleaseNotesSanitizer.shortNotificationSummary(releaseInfo.releaseNotes)
        }
    }

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getLastNotifiedTag(): String? = prefs.getString(KEY_LAST_NOTIFIED_TAG, null)?.takeIf { it.isNotBlank() }

    fun getDismissedTag(): String? = prefs.getString(KEY_DISMISSED_TAG, null)?.takeIf { it.isNotBlank() }

    /**
     * Prevents duplicate notifications for the same release tag/version and suppresses tags
     * explicitly deferred via "Later" until a newer release tag arrives.
     */
    fun shouldNotifyForRelease(releaseInfo: AppReleaseInfo, forceNotify: Boolean = false): Boolean {
        if (!releaseInfo.isUpdateAvailable) return false
        val tag = releaseInfo.tagName.trim().ifBlank { releaseInfo.versionName.trim() }
        if (tag.isEmpty()) return false
        if (forceNotify) return true
        val lastNotified = getLastNotifiedTag()
        val dismissed = getDismissedTag()
        return !tag.equals(lastNotified, ignoreCase = true) && !tag.equals(dismissed, ignoreCase = true)
    }

    fun hasNotificationPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    CHANNEL_NAME,
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = CHANNEL_DESCRIPTION
                    enableVibration(true)
                    setShowBadge(true)
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    /**
     * Posts a clean Android update notification if [releaseInfo] has not already been notified
     * or deferred. Returns true if a notification was dispatched.
     */
    fun notifyUpdateAvailable(releaseInfo: AppReleaseInfo, forceNotify: Boolean = false): Boolean {
        if (!shouldNotifyForRelease(releaseInfo, forceNotify)) return false
        if (!hasNotificationPermission()) return false

        ensureNotificationChannel()

        val tag = releaseInfo.tagName.trim().ifBlank { "v${releaseInfo.versionName}" }
        val title = formatNotificationTitle(releaseInfo)
        val body = formatNotificationBody(releaseInfo)

        val updateNowIntent = Intent(appContext, MainActivity::class.java).apply {
            action = ACTION_UPDATE_NOW
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
            putExtra(EXTRA_UPDATE_ACTION, ACTION_UPDATE_NOW)
            putExtra(EXTRA_UPDATE_TAG, tag)
            putExtra(EXTRA_UPDATE_CHANNEL, if (isBetaRelease(releaseInfo)) "beta" else "stable")
        }
        val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val updateNowPendingIntent = PendingIntent.getActivity(
            appContext,
            NOTIFICATION_ID + 1,
            updateNowIntent,
            pendingFlags
        )

        val laterIntent = Intent(appContext, UpdateNotificationActionReceiver::class.java).apply {
            action = ACTION_UPDATE_LATER
            putExtra(EXTRA_UPDATE_TAG, tag)
        }
        val laterPendingIntent = PendingIntent.getBroadcast(
            appContext,
            NOTIFICATION_ID + 2,
            laterIntent,
            pendingFlags
        )

        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(updateNowPendingIntent)
            .addAction(0, "Update Now", updateNowPendingIntent)
            .addAction(0, "Later", laterPendingIntent)
            .build()

        return try {
            NotificationManagerCompat.from(appContext).notify(NOTIFICATION_ID, notification)
            prefs.edit().putString(KEY_LAST_NOTIFIED_TAG, tag).apply()
            true
        } catch (_: SecurityException) {
            false
        } catch (_: Exception) {
            false
        }
    }

    fun markTagDismissed(tagName: String) {
        val clean = tagName.trim()
        if (clean.isNotEmpty()) {
            prefs.edit().putString(KEY_DISMISSED_TAG, clean).apply()
        }
        cancelNotification()
    }

    fun cancelNotification() {
        try {
            NotificationManagerCompat.from(appContext).cancel(NOTIFICATION_ID)
        } catch (_: Exception) {}
    }

    fun clearNotificationHistory() {
        prefs.edit()
            .remove(KEY_LAST_NOTIFIED_TAG)
            .remove(KEY_DISMISSED_TAG)
            .apply()
    }
}
