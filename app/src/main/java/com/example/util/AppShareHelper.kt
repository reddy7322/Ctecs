package com.example.util

import android.app.Activity
import android.content.Context
import android.content.Intent

/**
 * Permanent public App Share Link helper for CTECS.
 *
 * Uses the permanent Cloudflare Worker URL (`https://ctecs.tvtel.workers.dev/`)
 * as the single official public sharing and download link across the entire application.
 * Never generates temporary links, direct APK links, GitHub release links, or version-specific links.
 */
object AppShareHelper {
    const val OFFICIAL_SHARE_URL: String = "https://ctecs.tvtel.workers.dev/"
    const val SHARE_CARD_TITLE: String = "Share CTECS"
    const val SHARE_CARD_SUBTITLE: String =
        "Help others discover CTECS. Share the official app link with friends and colleagues."
    const val SHARE_BUTTON_LABEL: String = "Share App"

    const val SHARE_HEADLINE: String = "CTECS – Highway Timestamp Camera & Survey App"
    const val SHARE_DESCRIPTION: String =
        "Explore CTECS, a highway timestamp camera and survey application."
    const val SHARE_DOWNLOAD_PROMPT: String =
        "Download the application using the official link:"

    /**
     * Builds the exact official share message with the permanent public Worker URL.
     */
    fun buildShareMessage(): String {
        return buildString {
            appendLine(SHARE_HEADLINE)
            appendLine()
            appendLine(SHARE_DESCRIPTION)
            appendLine()
            appendLine(SHARE_DOWNLOAD_PROMPT)
            appendLine()
            append(OFFICIAL_SHARE_URL)
        }
    }

    /**
     * Creates the underlying `Intent.ACTION_SEND` (`text/plain`) intent containing
     * the formatted CTECS app share message and permanent official link.
     */
    fun createSendIntent(): Intent {
        val shareText = buildShareMessage()
        return Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, SHARE_HEADLINE)
            putExtra(Intent.EXTRA_TITLE, SHARE_CARD_TITLE)
            putExtra(Intent.EXTRA_TEXT, shareText)
        }
    }

    /**
     * Creates the native Android Share Sheet chooser intent (`Intent.createChooser`)
     * ready to launch across WhatsApp, Telegram, SMS, Email, Copy to Clipboard,
     * Quick Share / Nearby Share, Bluetooth, and other installed apps.
     */
    fun createChooserIntent(context: Context? = null): Intent {
        val sendIntent = createSendIntent()
        return Intent.createChooser(sendIntent, SHARE_CARD_TITLE).apply {
            if (context != null && context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    /**
     * Opens the native Android Share Sheet (`Intent.ACTION_SEND` + `Intent.createChooser()`)
     * safely without crashing if no activity is available.
     */
    fun shareApp(context: Context): Boolean {
        return try {
            val chooserIntent = createChooserIntent(context)
            context.startActivity(chooserIntent)
            true
        } catch (_: Exception) {
            false
        }
    }
}
