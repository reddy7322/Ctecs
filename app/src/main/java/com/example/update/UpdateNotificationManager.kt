package com.example.update

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import java.io.File

/**
 * Manages CTECS app-update Android system notifications using the monochrome
 * brand small icon and consistent dark/accent branding across Android 8–16.
 *
 * Strictly never triggers silent installation or bypasses Android's installer.
 */
object UpdateNotificationManager {
    const val CHANNEL_UPDATES = "ctecs_app_updates"
    const val CHANNEL_DOWNLOADS = "ctecs_app_update_downloads"

    const val NOTIFICATION_ID_UPDATE_AVAILABLE = 41001
    const val NOTIFICATION_ID_DOWNLOAD = 41002
    const val NOTIFICATION_ID_READY = 41003
    const val NOTIFICATION_ID_FAILED = 41004

    const val EXTRA_OPEN_UPDATE_DETAILS = "com.example.update.EXTRA_OPEN_UPDATE_DETAILS"
    const val EXTRA_OPEN_UPDATE_SETTINGS = "com.example.update.EXTRA_OPEN_UPDATE_SETTINGS"

    const val ACTION_DOWNLOAD_UPDATE = "com.example.update.ACTION_DOWNLOAD_UPDATE"
    const val ACTION_PAUSE_DOWNLOAD = "com.example.update.ACTION_PAUSE_DOWNLOAD"
    const val ACTION_RESUME_DOWNLOAD = "com.example.update.ACTION_RESUME_DOWNLOAD"
    const val ACTION_CANCEL_DOWNLOAD = "com.example.update.ACTION_CANCEL_DOWNLOAD"
    const val ACTION_RETRY_DOWNLOAD = "com.example.update.ACTION_RETRY_DOWNLOAD"
    const val ACTION_INSTALL_UPDATE = "com.example.update.ACTION_INSTALL_UPDATE"
    const val ACTION_DISMISS_UPDATE = "com.example.update.ACTION_DISMISS_UPDATE"

    const val EXTRA_RELEASE_TAG = "extra_release_tag"
    const val EXTRA_VERSION_NAME = "extra_version_name"
    const val EXTRA_CHANNEL = "extra_channel"
    const val EXTRA_APK_URL = "extra_apk_url"
    const val EXTRA_APK_FILE_NAME = "extra_apk_file_name"
    const val EXTRA_APK_SIZE = "extra_apk_size"
    const val EXTRA_REMOTE_VERSION_CODE = "extra_remote_version_code"
    const val EXTRA_EXPECTED_SHA256 = "extra_expected_sha256"
    const val EXTRA_SHA256_ASSET_URL = "extra_sha256_asset_url"
    const val EXTRA_APK_PATH = "extra_apk_path"

    private val STABLE_ACCENT_COLOR = Color.parseColor("#3B82F6")
    private val BETA_ACCENT_COLOR = Color.parseColor("#F59E0B")
    private val ERROR_ACCENT_COLOR = Color.parseColor("#EF4444")
    private val SUCCESS_ACCENT_COLOR = Color.parseColor("#10B981")

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        val updatesChannel = NotificationChannel(
            CHANNEL_UPDATES,
            "App Updates",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Alerts when a new CTECS update is available or ready to install."
            enableLights(true)
            setShowBadge(true)
        }

        val downloadsChannel = NotificationChannel(
            CHANNEL_DOWNLOADS,
            "Update Downloads",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Silent progress updates while downloading a CTECS APK in the background."
            enableVibration(false)
            setSound(null, null)
            setShowBadge(false)
        }

        nm.createNotificationChannel(updatesChannel)
        nm.createNotificationChannel(downloadsChannel)
    }

    fun canPostNotifications(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }
    }

    private fun accentForChannel(channel: String): Int =
        if (channel.equals("beta", ignoreCase = true)) BETA_ACCENT_COLOR else STABLE_ACCENT_COLOR

    private fun createOpenAppPendingIntent(
        context: Context,
        requestCode: Int,
        openDetails: Boolean,
        destination: com.example.navigation.NotificationDestination = if (openDetails) {
            com.example.navigation.NotificationDestination.APP_UPDATE_AVAILABLE
        } else {
            com.example.navigation.NotificationDestination.UPDATE_SETTINGS
        },
        notificationId: Int = if (openDetails) NOTIFICATION_ID_UPDATE_AVAILABLE else NOTIFICATION_ID_DOWNLOAD,
        filePath: String? = null,
        actionLabel: String = if (openDetails) "check_update" else "open"
    ): PendingIntent {
        return com.example.navigation.NotificationNavigationManager.createPendingIntent(
            context = context,
            request = com.example.navigation.NotificationNavigationRequest(
                notificationId = notificationId,
                notificationType = destination.wireValue,
                destination = destination,
                filePath = filePath,
                actionLabel = actionLabel
            ),
            requestCode = requestCode
        )
    }

    private fun createActionBroadcastIntent(
        context: Context,
        action: String,
        requestCode: Int,
        extras: Intent.() -> Unit = {}
    ): PendingIntent {
        val intent = Intent(context, CtecsUpdateActionReceiver::class.java).apply {
            this.action = action
            extras()
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun Intent.putReleaseExtras(release: AppReleaseInfo) {
        putExtra(EXTRA_RELEASE_TAG, release.tagName)
        putExtra(EXTRA_VERSION_NAME, release.versionName)
        putExtra(EXTRA_CHANNEL, release.channel)
        putExtra(EXTRA_APK_URL, release.apkDownloadUrl.orEmpty())
        putExtra(EXTRA_APK_FILE_NAME, release.apkFileName.ifBlank { "Ctecs-${release.tagName}.apk" })
        putExtra(EXTRA_APK_SIZE, release.apkSize)
        putExtra(EXTRA_REMOTE_VERSION_CODE, release.remoteVersionCode ?: -1)
        putExtra(EXTRA_EXPECTED_SHA256, release.expectedSha256.orEmpty())
        putExtra(EXTRA_SHA256_ASSET_URL, release.sha256AssetUrl.orEmpty())
    }

    fun showUpdateAvailableNotification(
        context: Context,
        release: AppReleaseInfo,
        forceManual: Boolean = false
    ): Boolean {
        ensureChannels(context)
        if (!canPostNotifications(context)) return false
        if (!UpdatePreferencesStore.shouldPostUpdateAvailableNotification(
                context = context,
                channel = release.channel,
                tagName = release.tagName,
                forceManual = forceManual
            )
        ) {
            return false
        }

        val isBeta = release.isBeta || release.channel.equals("beta", ignoreCase = true)
        val title = if (isBeta) {
            "CTECS Beta ${release.tagName} available"
        } else {
            "CTECS ${release.tagName} available"
        }
        val sizeText = if (release.apkSize > 0L) {
            " · ${UpdateFormatUtils.formatBytes(release.apkSize)}"
        } else {
            ""
        }
        val summary = "New update ready to download$sizeText"

        val openDetailsPi = createOpenAppPendingIntent(context, 41101, openDetails = true)
        val downloadPi = createActionBroadcastIntent(context, ACTION_DOWNLOAD_UPDATE, 41102) {
            putReleaseExtras(release)
        }
        val dismissPi = createActionBroadcastIntent(context, ACTION_DISMISS_UPDATE, 41103) {
            putExtra(EXTRA_RELEASE_TAG, release.tagName)
            putExtra(EXTRA_CHANNEL, release.channel)
        }

        val notification = com.example.navigation.CtecsNotificationBranding.applyBranding(
            NotificationCompat.Builder(context, CHANNEL_UPDATES),
            context,
            accentForChannel(release.channel)
        )
            .setContentTitle(title)
            .setContentText(summary)
            .setStyle(NotificationCompat.BigTextStyle().bigText(summary))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setContentIntent(openDetailsPi)
            .setDeleteIntent(dismissPi)
            .apply {
                if (!release.apkDownloadUrl.isNullOrBlank()) {
                    addAction(0, "Download", downloadPi)
                }
                addAction(0, "Check Update", openDetailsPi)
            }
            .build()

        return postSafely(context, NOTIFICATION_ID_UPDATE_AVAILABLE, notification).also { posted ->
            if (posted) {
                UpdatePreferencesStore.markUpdateAvailableNotified(
                    context = context,
                    channel = release.channel,
                    tagName = release.tagName
                )
            }
        }
    }

    fun buildDownloadProgressNotification(
        context: Context,
        releaseTag: String,
        channel: String,
        apkFileName: String,
        progress: UpdateDownloadProgress,
        isPaused: Boolean = false,
        isVerifying: Boolean = false,
        apkUrl: String = "",
        apkSize: Long = 0L,
        versionName: String = "",
        remoteVersionCode: Int = -1,
        expectedSha256: String = "",
        sha256AssetUrl: String = ""
    ): Notification {
        ensureChannels(context)
        val pct = (progress.progress.coerceIn(0f, 1f) * 100f).toInt()
        val title = when {
            isVerifying -> "Verifying $releaseTag..."
            isPaused -> "Paused: $apkFileName ($pct%)"
            else -> "Downloading $releaseTag ($pct%)"
        }
        val subtitle = when {
            isVerifying -> "Checking package integrity and signature"
            else -> UpdateFormatUtils.formatProgressLine(
                downloadedBytes = progress.downloadedBytes,
                totalBytes = if (progress.totalBytes > 0L) progress.totalBytes else apkSize,
                speedBytesPerSec = if (isPaused) 0L else progress.speedBytesPerSec,
                etaSeconds = if (isPaused) null else progress.etaSeconds
            ).ifBlank { apkFileName }
        }

        val openSettingsPi = createOpenAppPendingIntent(context, 41201, openDetails = false)
        val builder = com.example.navigation.CtecsNotificationBranding.applyBranding(
            NotificationCompat.Builder(context, CHANNEL_DOWNLOADS),
            context,
            accentForChannel(channel)
        )
            .setContentTitle(title)
            .setContentText(subtitle)
            .setSubText(apkFileName)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setOngoing(!isPaused)
            .setAutoCancel(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setContentIntent(openSettingsPi)
            .setProgress(100, pct, isVerifying || (progress.totalBytes <= 0L && !isPaused))

        if (!isVerifying) {
            if (isPaused) {
                val resumePi = createActionBroadcastIntent(context, ACTION_RESUME_DOWNLOAD, 41202) {
                    putExtra(EXTRA_RELEASE_TAG, releaseTag)
                    putExtra(EXTRA_VERSION_NAME, versionName)
                    putExtra(EXTRA_CHANNEL, channel)
                    putExtra(EXTRA_APK_URL, apkUrl)
                    putExtra(EXTRA_APK_FILE_NAME, apkFileName)
                    putExtra(EXTRA_APK_SIZE, apkSize)
                    putExtra(EXTRA_REMOTE_VERSION_CODE, remoteVersionCode)
                    putExtra(EXTRA_EXPECTED_SHA256, expectedSha256)
                    putExtra(EXTRA_SHA256_ASSET_URL, sha256AssetUrl)
                }
                builder.addAction(0, "Resume", resumePi)
            } else {
                val pausePi = createActionBroadcastIntent(context, ACTION_PAUSE_DOWNLOAD, 41203)
                builder.addAction(0, "Pause", pausePi)
            }
            val cancelPi = createActionBroadcastIntent(context, ACTION_CANCEL_DOWNLOAD, 41204) {
                putExtra(EXTRA_APK_FILE_NAME, apkFileName)
            }
            builder.addAction(0, "Cancel", cancelPi)
        }

        return builder.build()
    }

    fun showDownloadProgressNotification(
        context: Context,
        releaseTag: String,
        channel: String,
        apkFileName: String,
        progress: UpdateDownloadProgress,
        isPaused: Boolean = false,
        isVerifying: Boolean = false,
        apkUrl: String = "",
        apkSize: Long = 0L,
        versionName: String = "",
        remoteVersionCode: Int = -1,
        expectedSha256: String = "",
        sha256AssetUrl: String = ""
    ) {
        if (!canPostNotifications(context)) return
        val notification = buildDownloadProgressNotification(
            context = context,
            releaseTag = releaseTag,
            channel = channel,
            apkFileName = apkFileName,
            progress = progress,
            isPaused = isPaused,
            isVerifying = isVerifying,
            apkUrl = apkUrl,
            apkSize = apkSize,
            versionName = versionName,
            remoteVersionCode = remoteVersionCode,
            expectedSha256 = expectedSha256,
            sha256AssetUrl = sha256AssetUrl
        )
        postSafely(context, NOTIFICATION_ID_DOWNLOAD, notification)
    }

    fun showUpdateReadyToInstallNotification(
        context: Context,
        releaseTag: String,
        channel: String,
        apkFile: File,
        signatureVerified: Boolean,
        sha256Verified: Boolean?
    ) {
        ensureChannels(context)
        cancelNotification(context, NOTIFICATION_ID_DOWNLOAD)
        if (!canPostNotifications(context)) return

        val verificationSummary = buildString {
            append(if (signatureVerified) "Signature verified" else "Package checked")
            if (sha256Verified == true) append(" · SHA-256 verified")
            append(". Tap Install to open Android installer.")
        }
        val openSettingsPi = createOpenAppPendingIntent(
            context = context,
            requestCode = 41301,
            openDetails = false,
            destination = com.example.navigation.NotificationDestination.DOWNLOAD_COMPLETE,
            notificationId = NOTIFICATION_ID_READY,
            filePath = apkFile.absolutePath,
            actionLabel = "install_screen"
        )
        val installPi = createActionBroadcastIntent(context, ACTION_INSTALL_UPDATE, 41302) {
            putExtra(EXTRA_APK_PATH, apkFile.absolutePath)
            putExtra(EXTRA_RELEASE_TAG, releaseTag)
            putExtra(EXTRA_CHANNEL, channel)
        }

        val notification = com.example.navigation.CtecsNotificationBranding.applyBranding(
            NotificationCompat.Builder(context, CHANNEL_UPDATES),
            context,
            SUCCESS_ACCENT_COLOR
        )
            .setContentTitle("CTECS $releaseTag ready to install")
            .setContentText(verificationSummary)
            .setStyle(NotificationCompat.BigTextStyle().bigText(verificationSummary))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setAutoCancel(true)
            .setContentIntent(openSettingsPi)
            .addAction(0, "Install", installPi)
            .build()

        postSafely(context, NOTIFICATION_ID_READY, notification)
    }

    fun showUpdateFailedNotification(
        context: Context,
        releaseTag: String,
        channel: String,
        reason: String,
        canRetry: Boolean,
        apkUrl: String = "",
        apkFileName: String = "",
        apkSize: Long = 0L,
        versionName: String = "",
        remoteVersionCode: Int = -1,
        expectedSha256: String = "",
        sha256AssetUrl: String = ""
    ) {
        ensureChannels(context)
        cancelNotification(context, NOTIFICATION_ID_DOWNLOAD)
        if (!canPostNotifications(context)) return

        val openSettingsPi = createOpenAppPendingIntent(
            context = context,
            requestCode = 41401,
            openDetails = false,
            destination = com.example.navigation.NotificationDestination.UPDATE_SETTINGS,
            notificationId = NOTIFICATION_ID_FAILED,
            actionLabel = "open"
        )
        val safeReason = sanitizeNotificationMessage(reason)
        val builder = com.example.navigation.CtecsNotificationBranding.applyBranding(
            NotificationCompat.Builder(context, CHANNEL_UPDATES),
            context,
            ERROR_ACCENT_COLOR
        )
            .setContentTitle(if (canRetry) "Update download failed" else "Update verification failed")
            .setContentText(safeReason)
            .setStyle(NotificationCompat.BigTextStyle().bigText(safeReason))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setAutoCancel(true)
            .setContentIntent(openSettingsPi)

        if (canRetry && apkUrl.isNotBlank()) {
            val retryPi = createActionBroadcastIntent(context, ACTION_RETRY_DOWNLOAD, 41402) {
                putExtra(EXTRA_RELEASE_TAG, releaseTag)
                putExtra(EXTRA_VERSION_NAME, versionName)
                putExtra(EXTRA_CHANNEL, channel)
                putExtra(EXTRA_APK_URL, apkUrl)
                putExtra(EXTRA_APK_FILE_NAME, apkFileName)
                putExtra(EXTRA_APK_SIZE, apkSize)
                putExtra(EXTRA_REMOTE_VERSION_CODE, remoteVersionCode)
                putExtra(EXTRA_EXPECTED_SHA256, expectedSha256)
                putExtra(EXTRA_SHA256_ASSET_URL, sha256AssetUrl)
            }
            builder.addAction(0, "Retry", retryPi)
        }

        postSafely(context, NOTIFICATION_ID_FAILED, builder.build())
    }

    fun cancelNotification(context: Context, id: Int) {
        try {
            NotificationManagerCompat.from(context).cancel(id)
        } catch (_: Throwable) {}
    }

    fun cancelAllUpdateNotifications(context: Context) {
        cancelNotification(context, NOTIFICATION_ID_UPDATE_AVAILABLE)
        cancelNotification(context, NOTIFICATION_ID_DOWNLOAD)
        cancelNotification(context, NOTIFICATION_ID_READY)
        cancelNotification(context, NOTIFICATION_ID_FAILED)
    }

    private fun sanitizeNotificationMessage(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isBlank() ||
            trimmed.contains("github", ignoreCase = true) ||
            trimmed.contains("githubusercontent", ignoreCase = true) ||
            trimmed.contains("reddy7322", ignoreCase = true)
        ) {
            return "Unable to download the update right now. Tap Retry to try again."
        }
        return trimmed
    }

    private fun postSafely(context: Context, id: Int, notification: Notification): Boolean {
        return try {
            NotificationManagerCompat.from(context).notify(id, notification)
            true
        } catch (_: SecurityException) {
            false
        } catch (_: Throwable) {
            false
        }
    }
}
