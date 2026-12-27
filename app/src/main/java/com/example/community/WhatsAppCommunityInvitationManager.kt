package com.example.community

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Manages the once-per-calendar-day CTECS WhatsApp Community startup invitation.
 *
 * - Stores the last displayed local calendar date (`yyyy-MM-dd`) persistently in SharedPreferences
 *   so app restarts on the same day never show the popup repeatedly.
 * - Automatically becomes eligible again on the following calendar day.
 * - Respects the user's Settings preference (`Show Daily Invitation: ON/OFF`).
 */
class WhatsAppCommunityInvitationManager(
    private val prefs: SharedPreferences,
    private val currentDateProvider: () -> String = { currentLocalCalendarDate() }
) {
    constructor(context: Context) : this(
        prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    )

    fun isDailyInvitationEnabled(): Boolean {
        return prefs.getBoolean(KEY_DAILY_INVITATION_ENABLED, true)
    }

    fun setDailyInvitationEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_DAILY_INVITATION_ENABLED, enabled).apply()
    }

    fun getLastShownDate(): String? {
        return prefs.getString(KEY_LAST_SHOWN_DATE, null)?.takeIf { it.isNotBlank() }
    }

    /**
     * Returns true only if the user has daily invitations enabled AND the popup has not yet
     * been shown on the current local calendar day.
     */
    fun shouldShowToday(): Boolean {
        if (!isDailyInvitationEnabled()) return false
        val today = currentDateProvider()
        val lastShown = getLastShownDate()
        return lastShown != today
    }

    /**
     * Records today's local calendar date persistently so the invitation will not appear again
     * until the next calendar day.
     */
    fun markShownToday() {
        prefs.edit().putString(KEY_LAST_SHOWN_DATE, currentDateProvider()).apply()
    }

    companion object {
        const val PREFS_NAME = "ctecs_whatsapp_community_prefs"
        const val KEY_DAILY_INVITATION_ENABLED = "show_daily_invitation"
        const val KEY_LAST_SHOWN_DATE = "last_shown_date"

        const val WHATSAPP_GROUP_INVITE_URL =
            "https://chat.whatsapp.com/EJf6SqAjuBMEIs3cuNyrVY?s=cl&p=a&iam=2"

        fun currentLocalCalendarDate(nowMs: Long = System.currentTimeMillis()): String {
            val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
            return fmt.format(Date(nowMs))
        }

        fun createInviteIntent(): Intent {
            return Intent(Intent.ACTION_VIEW, Uri.parse(WHATSAPP_GROUP_INVITE_URL)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }

        /**
         * Opens the WhatsApp group invitation URL via Android's native Intent resolver.
         * Opens directly in WhatsApp when installed, or falls back to a supported browser.
         * Never automatically joins the group.
         */
        fun openWhatsAppGroupInvite(context: Context): Boolean {
            return runCatching {
                context.startActivity(createInviteIntent())
                true
            }.getOrDefault(false)
        }

        /**
         * Opens WhatsApp (or the standard Android share sheet fallback) with the prepared
         * announcement text so the user can share it manually into the community group.
         * Never claims automatic delivery succeeded.
         */
        fun shareAnnouncementOnWhatsApp(context: Context, message: String): Boolean {
            if (message.isBlank()) return false
            val pm = context.packageManager
            val preferredPackages = listOf("com.whatsapp", "com.whatsapp.w4b")
            for (pkg in preferredPackages) {
                val targetIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, message)
                    setPackage(pkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val canHandle = runCatching { targetIntent.resolveActivity(pm) != null }.getOrDefault(false)
                if (canHandle) {
                    val launched = runCatching {
                        context.startActivity(targetIntent)
                        true
                    }.getOrDefault(false)
                    if (launched) return true
                }
            }
            val chooser = Intent.createChooser(
                Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, message)
                },
                "Share update announcement"
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return runCatching {
                context.startActivity(chooser)
                true
            }.getOrDefault(false)
        }
    }
}
