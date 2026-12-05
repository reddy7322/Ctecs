package com.example.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Handles the "Later" action directly from CTECS update notifications without opening the app.
 */
class UpdateNotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != UpdateNotificationManager.ACTION_UPDATE_LATER) return
        val tag = intent.getStringExtra(UpdateNotificationManager.EXTRA_UPDATE_TAG).orEmpty()
        val manager = UpdateNotificationManager(context)
        if (tag.isNotBlank()) {
            manager.markTagDismissed(tag)
        } else {
            manager.cancelNotification()
        }
    }
}
