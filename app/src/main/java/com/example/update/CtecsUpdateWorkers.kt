package com.example.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Schedules deduplicated WorkManager jobs for periodic update checks and
 * resumable background APK downloads respecting user network preferences.
 */
object UpdateWorkScheduler {
    const val PERIODIC_CHECK_WORK_NAME = "ctecs_periodic_update_check"
    const val DOWNLOAD_WORK_NAME = "ctecs_apk_background_download"

    private const val CHECK_INTERVAL_HOURS = 12L

    fun syncPeriodicCheck(context: Context) {
        val prefs = UpdatePreferencesStore.load(context)
        val wm = runCatching { WorkManager.getInstance(context.applicationContext) }.getOrNull() ?: return
        if (!prefs.autoCheckEnabled) {
            wm.cancelUniqueWork(PERIODIC_CHECK_WORK_NAME)
            return
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .build()

        val request = PeriodicWorkRequestBuilder<CtecsUpdateCheckWorker>(
            CHECK_INTERVAL_HOURS,
            TimeUnit.HOURS
        )
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
            .build()

        wm.enqueueUniquePeriodicWork(
            PERIODIC_CHECK_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    fun enqueueBackgroundDownload(
        context: Context,
        release: AppReleaseInfo,
        forceReplace: Boolean = false
    ): Boolean {
        val apkUrl = release.apkDownloadUrl.orEmpty()
        if (apkUrl.isBlank()) return false
        val wm = runCatching { WorkManager.getInstance(context.applicationContext) }.getOrNull() ?: return false
        val prefs = UpdatePreferencesStore.load(context)
        val networkType = if (prefs.wifiOnlyDownload || !prefs.allowMobileDataDownload) {
            NetworkType.UNMETERED
        } else {
            NetworkType.CONNECTED
        }

        UpdateDownloadBus.resetControlFlags()
        val fileName = release.apkFileName.ifBlank { "Ctecs-${release.tagName}.apk" }

        val input = workDataOf(
            CtecsUpdateDownloadWorker.KEY_RELEASE_TAG to release.tagName,
            CtecsUpdateDownloadWorker.KEY_VERSION_NAME to release.versionName,
            CtecsUpdateDownloadWorker.KEY_CHANNEL to release.channel,
            CtecsUpdateDownloadWorker.KEY_APK_URL to apkUrl,
            CtecsUpdateDownloadWorker.KEY_APK_FILE_NAME to fileName,
            CtecsUpdateDownloadWorker.KEY_APK_SIZE to release.apkSize,
            CtecsUpdateDownloadWorker.KEY_REMOTE_VERSION_CODE to (release.remoteVersionCode ?: -1),
            CtecsUpdateDownloadWorker.KEY_EXPECTED_SHA256 to release.expectedSha256.orEmpty(),
            CtecsUpdateDownloadWorker.KEY_SHA256_ASSET_URL to release.sha256AssetUrl.orEmpty()
        )

        val request = OneTimeWorkRequestBuilder<CtecsUpdateDownloadWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(networkType)
                    .build()
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .setInputData(input)
            .build()

        UpdateDownloadBus.emit(
            UpdateDownloadSnapshot(
                status = UpdateDownloadStatus.QUEUED,
                releaseTag = release.tagName,
                versionName = release.versionName,
                channel = release.channel,
                apkFileName = fileName,
                totalBytes = release.apkSize
            )
        )

        wm.enqueueUniqueWork(
            DOWNLOAD_WORK_NAME,
            if (forceReplace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
            request
        )
        return true
    }

    fun cancelActiveDownloadWork(context: Context) {
        runCatching {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(DOWNLOAD_WORK_NAME)
        }
    }
}

/**
 * Periodic background worker that checks GitHub Releases for the active channel,
 * sends deduplicated update notifications, and optionally pre-downloads the APK
 * when auto-download is enabled (never auto-installs).
 */
class CtecsUpdateCheckWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val prefs = UpdatePreferencesStore.load(applicationContext)
        if (!prefs.autoCheckEnabled) {
            return Result.success()
        }

        val manager = AppUpdateManager(applicationContext)
        val channel = if (manager.isStableBuild()) {
            AppReleaseChannel.STABLE
        } else {
            manager.getSelectedUpdateChannel()
        }

        val outcome = manager.checkForUpdateDetailed(
            targetChannel = channel,
            isManual = false,
            forceBypassCache = false
        )
        UpdatePreferencesStore.recordLastCheckTimestamp(applicationContext)

        return when (outcome) {
            is UpdateCheckOutcome.UpdateAvailable -> {
                val release = outcome.release
                // Defensive strict Stable isolation check
                if (manager.isStableBuild() && (release.isBeta || release.isPrerelease)) {
                    return Result.success()
                }
                UpdateNotificationManager.showUpdateAvailableNotification(
                    context = applicationContext,
                    release = release,
                    forceManual = false
                )
                if (prefs.autoDownloadEnabled && !release.apkDownloadUrl.isNullOrBlank()) {
                    UpdateWorkScheduler.enqueueBackgroundDownload(
                        context = applicationContext,
                        release = release,
                        forceReplace = false
                    )
                }
                Result.success()
            }
            is UpdateCheckOutcome.NetworkError,
            is UpdateCheckOutcome.RateLimited -> {
                if (runAttemptCount < 2) Result.retry() else Result.success()
            }
            else -> Result.success()
        }
    }
}

/**
 * WorkManager worker executing resumable background APK downloads with live
 * progress notifications, expired-URL refresh, pause/cancel support, SHA-256
 * checksum validation, and signature verification.
 */
class CtecsUpdateDownloadWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val releaseTag = inputData.getString(KEY_RELEASE_TAG).orEmpty()
        val versionName = inputData.getString(KEY_VERSION_NAME).orEmpty()
        val channelKey = inputData.getString(KEY_CHANNEL).orEmpty().ifBlank { "stable" }
        val apkUrl = inputData.getString(KEY_APK_URL).orEmpty()
        val apkFileName = inputData.getString(KEY_APK_FILE_NAME).orEmpty()
            .ifBlank { "Ctecs-${releaseTag.ifBlank { "update" }}.apk" }
        val apkSize = inputData.getLong(KEY_APK_SIZE, 0L)
        val remoteVersionCode = inputData.getInt(KEY_REMOTE_VERSION_CODE, -1).takeIf { it > 0 }
        val inputExpectedSha256 = inputData.getString(KEY_EXPECTED_SHA256).orEmpty().ifBlank { null }
        val sha256AssetUrl = inputData.getString(KEY_SHA256_ASSET_URL).orEmpty().ifBlank { null }

        if (apkUrl.isBlank()) {
            UpdateDownloadBus.emit(
                UpdateDownloadSnapshot(
                    status = UpdateDownloadStatus.FAILED,
                    releaseTag = releaseTag,
                    versionName = versionName,
                    channel = channelKey,
                    apkFileName = apkFileName,
                    errorMessage = "Update download URL is missing.",
                    canRetry = false
                )
            )
            return Result.failure()
        }

        val manager = AppUpdateManager(applicationContext)
        val targetChannel = if (manager.isStableBuild()) {
            AppReleaseChannel.STABLE
        } else {
            AppReleaseChannel.fromKey(channelKey) ?: AppReleaseChannel.STABLE
        }

        val initialInfo = AppReleaseInfo(
            tagName = releaseTag,
            versionName = versionName,
            releaseName = "Ctecs $releaseTag",
            releaseNotes = "",
            publishedAt = "",
            apkDownloadUrl = apkUrl,
            apkSize = apkSize,
            htmlUrl = AppUpdateManager.REPO_URL,
            isUpdateAvailable = true,
            channel = targetChannel.key,
            isBeta = targetChannel == AppReleaseChannel.BETA,
            apkFileName = apkFileName,
            remoteVersionCode = remoteVersionCode,
            isPrerelease = targetChannel == AppReleaseChannel.BETA,
            hasValidApk = true,
            expectedSha256 = inputExpectedSha256,
            sha256AssetUrl = sha256AssetUrl
        )

        UpdateNotificationManager.cancelNotification(
            applicationContext,
            UpdateNotificationManager.NOTIFICATION_ID_FAILED
        )
        UpdateNotificationManager.cancelNotification(
            applicationContext,
            UpdateNotificationManager.NOTIFICATION_ID_UPDATE_AVAILABLE
        )

        val startNotif = UpdateNotificationManager.buildDownloadProgressNotification(
            context = applicationContext,
            releaseTag = releaseTag,
            channel = targetChannel.key,
            apkFileName = apkFileName,
            progress = UpdateDownloadProgress(totalBytes = apkSize),
            apkUrl = apkUrl,
            apkSize = apkSize,
            versionName = versionName,
            remoteVersionCode = remoteVersionCode ?: -1,
            expectedSha256 = inputExpectedSha256.orEmpty(),
            sha256AssetUrl = sha256AssetUrl.orEmpty()
        )
        promoteToForegroundSafely(startNotif)

        var lastNotifAtMs = 0L
        val result = manager.downloadApkResumable(
            downloadUrl = apkUrl,
            targetFileName = apkFileName,
            expectedSizeBytes = apkSize,
            maxRetries = 2,
            shouldPause = { UpdateDownloadBus.isPauseRequested() },
            shouldCancel = { isStopped || UpdateDownloadBus.isCancelRequested() },
            onRefreshDownloadUrl = {
                when (val fresh = manager.checkForUpdateDetailed(targetChannel, isManual = true, forceBypassCache = true)) {
                    is UpdateCheckOutcome.UpdateAvailable -> fresh.release.apkDownloadUrl
                    else -> null
                }
            },
            onProgress = { progress ->
                UpdateDownloadBus.emit(
                    UpdateDownloadSnapshot(
                        status = UpdateDownloadStatus.DOWNLOADING,
                        releaseTag = releaseTag,
                        versionName = versionName,
                        channel = targetChannel.key,
                        apkFileName = apkFileName,
                        downloadedBytes = progress.downloadedBytes,
                        totalBytes = if (progress.totalBytes > 0L) progress.totalBytes else apkSize,
                        progress = progress.progress,
                        speedBytesPerSec = progress.speedBytesPerSec,
                        etaSeconds = progress.etaSeconds
                    )
                )
                val now = System.currentTimeMillis()
                if (now - lastNotifAtMs >= 550L || progress.progress >= 1f) {
                    lastNotifAtMs = now
                    UpdateNotificationManager.showDownloadProgressNotification(
                        context = applicationContext,
                        releaseTag = releaseTag,
                        channel = targetChannel.key,
                        apkFileName = apkFileName,
                        progress = progress,
                        apkUrl = apkUrl,
                        apkSize = apkSize,
                        versionName = versionName,
                        remoteVersionCode = remoteVersionCode ?: -1,
                        expectedSha256 = inputExpectedSha256.orEmpty(),
                        sha256AssetUrl = sha256AssetUrl.orEmpty()
                    )
                }
            }
        )

        if (result.isFailure) {
            val ex = result.exceptionOrNull()
            return when (ex) {
                is AppUpdateManager.DownloadPausedException -> {
                    val pct = if (apkSize > 0L) (ex.downloadedBytes.toFloat() / apkSize.toFloat()).coerceIn(0f, 1f) else 0f
                    UpdateDownloadBus.emit(
                        UpdateDownloadSnapshot(
                            status = UpdateDownloadStatus.PAUSED,
                            releaseTag = releaseTag,
                            versionName = versionName,
                            channel = targetChannel.key,
                            apkFileName = apkFileName,
                            downloadedBytes = ex.downloadedBytes,
                            totalBytes = apkSize,
                            progress = pct,
                            errorMessage = "Download paused",
                            canRetry = true
                        )
                    )
                    UpdateNotificationManager.showDownloadProgressNotification(
                        context = applicationContext,
                        releaseTag = releaseTag,
                        channel = targetChannel.key,
                        apkFileName = apkFileName,
                        progress = UpdateDownloadProgress(
                            downloadedBytes = ex.downloadedBytes,
                            totalBytes = apkSize,
                            progress = pct
                        ),
                        isPaused = true,
                        apkUrl = apkUrl,
                        apkSize = apkSize,
                        versionName = versionName,
                        remoteVersionCode = remoteVersionCode ?: -1,
                        expectedSha256 = inputExpectedSha256.orEmpty(),
                        sha256AssetUrl = sha256AssetUrl.orEmpty()
                    )
                    Result.success()
                }
                is AppUpdateManager.DownloadCancelledException -> {
                    UpdateNotificationManager.cancelNotification(
                        applicationContext,
                        UpdateNotificationManager.NOTIFICATION_ID_DOWNLOAD
                    )
                    UpdatePreferencesStore.appendHistory(
                        applicationContext,
                        UpdateDownloadHistoryEntry(
                            id = "${releaseTag}_${System.currentTimeMillis()}",
                            versionName = versionName.ifBlank { releaseTag },
                            tagName = releaseTag,
                            channel = targetChannel.key,
                            apkFileName = apkFileName,
                            sizeBytes = apkSize,
                            status = UpdateDownloadStatus.CANCELLED,
                            timestampMs = System.currentTimeMillis()
                        )
                    )
                    UpdateDownloadBus.emit(
                        UpdateDownloadSnapshot(
                            status = UpdateDownloadStatus.CANCELLED,
                            releaseTag = releaseTag,
                            versionName = versionName,
                            channel = targetChannel.key,
                            apkFileName = apkFileName,
                            errorMessage = "Download cancelled",
                            canRetry = true
                        )
                    )
                    Result.success()
                }
                is AppUpdateManager.InsufficientStorageException -> {
                    val msg = ex.message ?: "Insufficient storage space to download this update."
                    recordFailure(releaseTag, versionName, targetChannel.key, apkFileName, apkSize, msg, UpdateDownloadStatus.FAILED, canRetry = false, apkUrl = apkUrl, remoteVersionCode = remoteVersionCode, expectedSha256 = inputExpectedSha256, sha256AssetUrl = sha256AssetUrl)
                    Result.failure()
                }
                else -> {
                    val rawMsg = ex?.message.orEmpty()
                    val safeMsg = if (rawMsg.isBlank() ||
                        rawMsg.contains("github", ignoreCase = true) ||
                        rawMsg.contains("githubusercontent", ignoreCase = true) ||
                        rawMsg.contains("reddy7322", ignoreCase = true)
                    ) {
                        "Unable to download update. Please check your connection and try again."
                    } else {
                        rawMsg
                    }
                    if (runAttemptCount < 1) {
                        Result.retry()
                    } else {
                        recordFailure(releaseTag, versionName, targetChannel.key, apkFileName, apkSize, safeMsg, UpdateDownloadStatus.FAILED, canRetry = true, apkUrl = apkUrl, remoteVersionCode = remoteVersionCode, expectedSha256 = inputExpectedSha256, sha256AssetUrl = sha256AssetUrl)
                        Result.failure()
                    }
                }
            }
        }

        val apkFile = result.getOrNull() ?: return Result.failure()

        // Verification stage: fetch trusted SHA-256 sidecar if not inline, then validate package/version/signature/checksum
        UpdateDownloadBus.emit(
            UpdateDownloadSnapshot(
                status = UpdateDownloadStatus.VERIFYING,
                releaseTag = releaseTag,
                versionName = versionName,
                channel = targetChannel.key,
                apkFileName = apkFile.name,
                apkFilePath = apkFile.absolutePath,
                downloadedBytes = apkFile.length(),
                totalBytes = apkFile.length(),
                progress = 1f
            )
        )
        UpdateNotificationManager.showDownloadProgressNotification(
            context = applicationContext,
            releaseTag = releaseTag,
            channel = targetChannel.key,
            apkFileName = apkFile.name,
            progress = UpdateDownloadProgress(
                downloadedBytes = apkFile.length(),
                totalBytes = apkFile.length(),
                progress = 1f
            ),
            isVerifying = true
        )

        val resolvedSha256 = manager.fetchExpectedSha256IfAvailable(initialInfo)
        val validation = withContext(Dispatchers.IO) {
            manager.validateDownloadedApk(
                apkFile = apkFile,
                expectedApkSize = apkSize,
                expectedVersionCode = remoteVersionCode,
                expectedVersionName = versionName.ifBlank { null },
                expectedSha256 = resolvedSha256
            )
        }

        if (!validation.isCompatible) {
            runCatching { apkFile.delete() }
            val reason = validation.errorReason ?: "Update integrity verification failed."
            recordFailure(
                releaseTag = releaseTag,
                versionName = versionName,
                channelKey = targetChannel.key,
                apkFileName = apkFile.name,
                apkSize = apkSize,
                message = reason,
                status = UpdateDownloadStatus.VERIFICATION_FAILED,
                canRetry = false,
                apkUrl = apkUrl,
                remoteVersionCode = remoteVersionCode,
                expectedSha256 = resolvedSha256,
                sha256AssetUrl = sha256AssetUrl
            )
            return Result.failure()
        }

        UpdatePreferencesStore.appendHistory(
            applicationContext,
            UpdateDownloadHistoryEntry(
                id = "${releaseTag}_${System.currentTimeMillis()}",
                versionName = versionName.ifBlank { releaseTag },
                tagName = releaseTag,
                channel = targetChannel.key,
                apkFileName = apkFile.name,
                sizeBytes = apkFile.length(),
                status = UpdateDownloadStatus.COMPLETED,
                timestampMs = System.currentTimeMillis(),
                signatureVerified = validation.signatureVerified,
                sha256Verified = validation.sha256Verified
            )
        )

        UpdateDownloadBus.emit(
            UpdateDownloadSnapshot(
                status = UpdateDownloadStatus.COMPLETED,
                releaseTag = releaseTag,
                versionName = versionName,
                channel = targetChannel.key,
                apkFileName = apkFile.name,
                apkFilePath = apkFile.absolutePath,
                downloadedBytes = apkFile.length(),
                totalBytes = apkFile.length(),
                progress = 1f,
                signatureVerified = validation.signatureVerified,
                sha256Verified = validation.sha256Verified
            )
        )

        UpdateNotificationManager.showUpdateReadyToInstallNotification(
            context = applicationContext,
            releaseTag = releaseTag,
            channel = targetChannel.key,
            apkFile = apkFile,
            signatureVerified = validation.signatureVerified,
            sha256Verified = validation.sha256Verified
        )

        return Result.success(
            workDataOf(
                KEY_APK_FILE_PATH to apkFile.absolutePath,
                KEY_RELEASE_TAG to releaseTag
            )
        )
    }

    private fun recordFailure(
        releaseTag: String,
        versionName: String,
        channelKey: String,
        apkFileName: String,
        apkSize: Long,
        message: String,
        status: UpdateDownloadStatus,
        canRetry: Boolean,
        apkUrl: String,
        remoteVersionCode: Int?,
        expectedSha256: String?,
        sha256AssetUrl: String?
    ) {
        UpdatePreferencesStore.appendHistory(
            applicationContext,
            UpdateDownloadHistoryEntry(
                id = "${releaseTag}_${System.currentTimeMillis()}",
                versionName = versionName.ifBlank { releaseTag },
                tagName = releaseTag,
                channel = channelKey,
                apkFileName = apkFileName,
                sizeBytes = apkSize,
                status = status,
                timestampMs = System.currentTimeMillis(),
                errorMessage = message
            )
        )
        UpdateDownloadBus.emit(
            UpdateDownloadSnapshot(
                status = status,
                releaseTag = releaseTag,
                versionName = versionName,
                channel = channelKey,
                apkFileName = apkFileName,
                errorMessage = message,
                canRetry = canRetry
            )
        )
        UpdateNotificationManager.showUpdateFailedNotification(
            context = applicationContext,
            releaseTag = releaseTag,
            channel = channelKey,
            reason = message,
            canRetry = canRetry,
            apkUrl = apkUrl,
            apkFileName = apkFileName,
            apkSize = apkSize,
            versionName = versionName,
            remoteVersionCode = remoteVersionCode ?: -1,
            expectedSha256 = expectedSha256.orEmpty(),
            sha256AssetUrl = sha256AssetUrl.orEmpty()
        )
    }

    private suspend fun promoteToForegroundSafely(notification: android.app.Notification) {
        try {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ForegroundInfo(
                    UpdateNotificationManager.NOTIFICATION_ID_DOWNLOAD,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                ForegroundInfo(
                    UpdateNotificationManager.NOTIFICATION_ID_DOWNLOAD,
                    notification
                )
            }
            setForeground(info)
        } catch (t: Throwable) {
            Log.w(TAG, "Proceeding with background download without foreground promotion: ${t.message}")
        }
    }

    companion object {
        private const val TAG = "CtecsUpdateWorker"

        const val KEY_RELEASE_TAG = "release_tag"
        const val KEY_VERSION_NAME = "version_name"
        const val KEY_CHANNEL = "channel"
        const val KEY_APK_URL = "apk_url"
        const val KEY_APK_FILE_NAME = "apk_file_name"
        const val KEY_APK_SIZE = "apk_size"
        const val KEY_REMOTE_VERSION_CODE = "remote_version_code"
        const val KEY_EXPECTED_SHA256 = "expected_sha256"
        const val KEY_SHA256_ASSET_URL = "sha256_asset_url"
        const val KEY_APK_FILE_PATH = "apk_file_path"
    }
}

/**
 * Handles interactive notification action buttons (Download, Pause, Resume, Cancel, Retry, Install, Dismiss).
 */
class CtecsUpdateActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            UpdateNotificationManager.ACTION_DOWNLOAD_UPDATE,
            UpdateNotificationManager.ACTION_RESUME_DOWNLOAD,
            UpdateNotificationManager.ACTION_RETRY_DOWNLOAD -> {
                val release = releaseFromIntent(intent) ?: return
                UpdateWorkScheduler.enqueueBackgroundDownload(
                    context = context,
                    release = release,
                    forceReplace = true
                )
            }
            UpdateNotificationManager.ACTION_PAUSE_DOWNLOAD -> {
                UpdateDownloadBus.requestPause()
            }
            UpdateNotificationManager.ACTION_CANCEL_DOWNLOAD -> {
                UpdateDownloadBus.requestCancel()
                UpdateWorkScheduler.cancelActiveDownloadWork(context)
                val fileName = intent.getStringExtra(UpdateNotificationManager.EXTRA_APK_FILE_NAME).orEmpty()
                if (fileName.isNotBlank()) {
                    val manager = AppUpdateManager(context)
                    runCatching { manager.getPartialApkFile(fileName).delete() }
                }
                UpdateNotificationManager.cancelNotification(
                    context,
                    UpdateNotificationManager.NOTIFICATION_ID_DOWNLOAD
                )
            }
            UpdateNotificationManager.ACTION_INSTALL_UPDATE -> {
                val path = intent.getStringExtra(UpdateNotificationManager.EXTRA_APK_PATH).orEmpty()
                if (path.isNotBlank()) {
                    val file = File(path)
                    if (file.exists()) {
                        AppUpdateManager(context).installApk(file)
                    }
                }
            }
            UpdateNotificationManager.ACTION_DISMISS_UPDATE -> {
                val tag = intent.getStringExtra(UpdateNotificationManager.EXTRA_RELEASE_TAG).orEmpty()
                val ch = intent.getStringExtra(UpdateNotificationManager.EXTRA_CHANNEL).orEmpty().ifBlank { "stable" }
                if (tag.isNotBlank()) {
                    UpdatePreferencesStore.markUpdateNotificationDismissed(context, ch, tag)
                }
            }
        }
    }

    private fun releaseFromIntent(intent: Intent): AppReleaseInfo? {
        val url = intent.getStringExtra(UpdateNotificationManager.EXTRA_APK_URL).orEmpty()
        if (url.isBlank()) return null
        val tag = intent.getStringExtra(UpdateNotificationManager.EXTRA_RELEASE_TAG).orEmpty()
        val versionName = intent.getStringExtra(UpdateNotificationManager.EXTRA_VERSION_NAME).orEmpty().ifBlank { tag }
        val channel = intent.getStringExtra(UpdateNotificationManager.EXTRA_CHANNEL).orEmpty().ifBlank { "stable" }
        val fileName = intent.getStringExtra(UpdateNotificationManager.EXTRA_APK_FILE_NAME).orEmpty()
            .ifBlank { "Ctecs-${tag.ifBlank { "update" }}.apk" }
        val size = intent.getLongExtra(UpdateNotificationManager.EXTRA_APK_SIZE, 0L)
        val remoteVc = intent.getIntExtra(UpdateNotificationManager.EXTRA_REMOTE_VERSION_CODE, -1).takeIf { it > 0 }
        val expectedSha = intent.getStringExtra(UpdateNotificationManager.EXTRA_EXPECTED_SHA256).orEmpty().ifBlank { null }
        val shaUrl = intent.getStringExtra(UpdateNotificationManager.EXTRA_SHA256_ASSET_URL).orEmpty().ifBlank { null }

        return AppReleaseInfo(
            tagName = tag,
            versionName = versionName,
            releaseName = "Ctecs $tag",
            releaseNotes = "",
            publishedAt = "",
            apkDownloadUrl = url,
            apkSize = size,
            htmlUrl = AppUpdateManager.REPO_URL,
            isUpdateAvailable = true,
            channel = channel,
            isBeta = channel.equals("beta", ignoreCase = true),
            apkFileName = fileName,
            remoteVersionCode = remoteVc,
            isPrerelease = channel.equals("beta", ignoreCase = true),
            hasValidApk = true,
            expectedSha256 = expectedSha,
            sha256AssetUrl = shaUrl
        )
    }
}

/**
 * Cleans up old downloaded APKs and clears update notifications immediately after
 * Android finishes installing a newer CTECS version.
 */
class CtecsPackageReplacedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        handlePackageReplaced(context, BuildConfig.VERSION_CODE)
    }

    companion object {
        fun handlePackageReplaced(context: Context, currentVersionCode: Int) {
            UpdateNotificationManager.cancelAllUpdateNotifications(context)
            UpdatePreferencesStore.clearNotificationDedup(context)
            UpdatePreferencesStore.detectAndRecordAppUpgrade(context, currentVersionCode)
            UpdateDownloadBus.reset()
            runCatching {
                val manager = AppUpdateManager(context)
                manager.getUpdateDownloadDir().listFiles()?.forEach { file ->
                    if (file.isFile && (file.name.endsWith(".apk") || file.name.endsWith(".part"))) {
                        file.delete()
                    }
                }
            }
            UpdateWorkScheduler.syncPeriodicCheck(context)
        }
    }
}
