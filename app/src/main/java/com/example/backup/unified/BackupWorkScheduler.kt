package com.example.backup.unified

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.data.AppDatabase
import com.example.data.CentralizedProjectRepository
import com.example.data.PreferencesManager
import java.util.Calendar
import java.util.concurrent.TimeUnit

/**
 * Android WorkManager scheduler for CTECS Automatic Backups.
 * Supports Every 6 Hours, Every 12 Hours, Daily, Every 2 Days, Weekly (with selectable days),
 * Monthly, and Custom intervals with charging, Wi-Fi/mobile data, device idle, preferred time,
 * exponential backoff retry, and success/failure notifications.
 */
object BackupWorkScheduler {

    const val UNIQUE_PERIODIC_WORK_NAME = "ctecs_periodic_auto_backup"
    const val NOTIFICATION_CHANNEL_ID = "ctecs_auto_backup_channel"
    private const val NOTIFICATION_ID = 49012

    /**
     * Calculates the next scheduled backup timestamp in epoch milliseconds honoring
     * [BackupScheduleConfig.frequency], [BackupScheduleConfig.preferredHour],
     * [BackupScheduleConfig.preferredMinute], and [BackupScheduleConfig.weeklyDays].
     */
    fun calculateNextRunEpochMs(
        config: BackupScheduleConfig,
        nowMs: Long = System.currentTimeMillis()
    ): Long {
        if (!config.autoBackupEnabled) return 0L

        val intervalHours = config.effectiveIntervalHours()
        if (config.frequency == BackupScheduleFrequency.EVERY_6_HOURS ||
            config.frequency == BackupScheduleFrequency.EVERY_12_HOURS ||
            (config.frequency == BackupScheduleFrequency.CUSTOM && intervalHours < 24L)
        ) {
            return nowMs + TimeUnit.HOURS.toMillis(intervalHours)
        }

        val cal = Calendar.getInstance().apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, config.preferredHour.coerceIn(0, 23))
            set(Calendar.MINUTE, config.preferredMinute.coerceIn(0, 59))
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        if (config.frequency == BackupScheduleFrequency.WEEKLY) {
            val allowedDays = config.weeklyDays.ifEmpty { setOf(Calendar.SUNDAY) }
            for (offsetDays in 0..7) {
                val candidate = (cal.clone() as Calendar).apply {
                    add(Calendar.DAY_OF_YEAR, offsetDays)
                }
                if (candidate.get(Calendar.DAY_OF_WEEK) in allowedDays && candidate.timeInMillis > nowMs) {
                    return candidate.timeInMillis
                }
            }
            cal.add(Calendar.DAY_OF_YEAR, 7)
            return cal.timeInMillis
        }

        if (cal.timeInMillis <= nowMs) {
            val daysToAdd = when (config.frequency) {
                BackupScheduleFrequency.DAILY -> 1
                BackupScheduleFrequency.EVERY_2_DAYS -> 2
                BackupScheduleFrequency.MONTHLY -> 30
                BackupScheduleFrequency.CUSTOM -> (intervalHours / 24L).coerceAtLeast(1L).toInt()
                else -> 1
            }
            cal.add(Calendar.DAY_OF_YEAR, daysToAdd)
        }
        return cal.timeInMillis
    }

    /**
     * Builds WorkManager [Constraints] from [BackupScheduleConfig].
     * Local-only backups never require network connectivity.
     */
    fun buildWorkConstraints(config: BackupScheduleConfig): Constraints {
        return Constraints.Builder()
            .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
            .setRequiresCharging(config.requireCharging)
            .setRequiresDeviceIdle(config.requireDeviceIdle)
            .setRequiresStorageNotLow(true)
            .build()
    }

    /**
     * Builds the [PeriodicWorkRequest] for scheduling (also directly inspectable in unit tests).
     */
    fun buildPeriodicWorkRequest(
        config: BackupScheduleConfig,
        nowMs: Long = System.currentTimeMillis()
    ): PeriodicWorkRequest {
        val repeatHours = when (config.frequency) {
            // For weekly backups with multiple selectable days, tick daily and check weekday inside worker
            BackupScheduleFrequency.WEEKLY -> 24L
            else -> config.effectiveIntervalHours().coerceAtLeast(1L)
        }
        val nextRunMs = calculateNextRunEpochMs(config, nowMs)
        val initialDelayMs = (nextRunMs - nowMs).coerceAtLeast(0L)

        val builder = PeriodicWorkRequestBuilder<CtecsAutoBackupWorker>(
            repeatHours,
            TimeUnit.HOURS
        )
            .setConstraints(buildWorkConstraints(config))
            .setInitialDelay(initialDelayMs, TimeUnit.MILLISECONDS)
            .addTag("ctecs_backup")
            .addTag("freq_${config.frequency.key}")

        // Android WorkManager / JobScheduler forbids explicit backoff criteria when requiresDeviceIdle is true
        if (config.autoRetryOnFailure && !config.requireDeviceIdle) {
            builder.setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15L, TimeUnit.MINUTES)
        }
        return builder.build()
    }

    /**
     * Applies [config] to WorkManager, scheduling or cancelling the periodic automatic backup job,
     * and persists the computed next scheduled timestamp in [configStore].
     */
    fun syncSchedule(
        context: Context,
        config: BackupScheduleConfig,
        configStore: BackupConfigStore = BackupConfigStore(context)
    ): Long {
        val wm = runCatching { WorkManager.getInstance(context.applicationContext) }.getOrNull()
        if (!config.autoBackupEnabled) {
            wm?.cancelUniqueWork(UNIQUE_PERIODIC_WORK_NAME)
            configStore.setNextScheduledEpochMs(0L)
            return 0L
        }
        val now = System.currentTimeMillis()
        val nextRunMs = calculateNextRunEpochMs(config, now)
        val request = buildPeriodicWorkRequest(config, now)
        wm?.enqueueUniquePeriodicWork(
            UNIQUE_PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
        configStore.setNextScheduledEpochMs(nextRunMs)
        return nextRunMs
    }

    internal fun postBackupNotification(
        context: Context,
        title: String,
        body: String,
        isSuccess: Boolean
    ) {
        runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    NOTIFICATION_CHANNEL_ID,
                    "CTECS Automatic Backups",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Notifications for scheduled CTECS backup completion and errors"
                }
                nm.createNotificationChannel(channel)
            }
            val accent = if (isSuccess) {
                com.example.navigation.CtecsNotificationBranding.ALERT_ARRIVAL_COLOR
            } else {
                com.example.navigation.CtecsNotificationBranding.ALERT_ERROR_COLOR
            }
            val openBackupPi = com.example.navigation.NotificationNavigationManager.createPendingIntent(
                context = context,
                request = com.example.navigation.NotificationNavigationRequest(
                    notificationId = NOTIFICATION_ID,
                    notificationType = if (isSuccess) "backup_complete" else "backup_failed",
                    destination = com.example.navigation.NotificationDestination.BACKUP_RESTORE,
                    actionLabel = "open"
                ),
                requestCode = NOTIFICATION_ID
            )
            val notif = com.example.navigation.CtecsNotificationBranding.applyBranding(
                NotificationCompat.Builder(context, NOTIFICATION_CHANNEL_ID),
                context,
                accent
            )
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setContentIntent(openBackupPi)
                .setAutoCancel(true)
                .build()
            nm.notify(NOTIFICATION_ID, notif)
        }
    }
}

/**
 * Background WorkManager worker executing scheduled CTECS backups safely off the UI thread.
 */
class CtecsAutoBackupWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val configStore = BackupConfigStore(applicationContext)
        val config = configStore.getConfig()
        if (!config.autoBackupEnabled) {
            return Result.success()
        }

        // For Weekly schedules with user-chosen weekdays, only execute on selected weekdays
        if (config.frequency == BackupScheduleFrequency.WEEKLY && config.weeklyDays.isNotEmpty()) {
            val today = Calendar.getInstance().get(Calendar.DAY_OF_WEEK)
            if (today !in config.weeklyDays) {
                val nextRun = BackupWorkScheduler.calculateNextRunEpochMs(config)
                configStore.setNextScheduledEpochMs(nextRun)
                return Result.success()
            }
        }

        // Encrypted backups require interactive password (we never store plaintext passwords); skip background run cleanly
        if (config.encryptionEnabled) {
            configStore.appendLog(
                BackupOperationLogEntry(
                    operation = "SCHEDULED_BACKUP",
                    success = false,
                    summary = "Scheduled backup skipped (encryption password required)",
                    details = "Disable password encryption for unattended automatic backups or run Backup Now manually."
                )
            )
            return Result.success()
        }

        val db = AppDatabase.getDatabase(applicationContext)
        val prefs = PreferencesManager(applicationContext)
        val projRepo = CentralizedProjectRepository.createDefault(applicationContext)
        val coordinator = UnifiedBackupCoordinator(
            context = applicationContext,
            database = db,
            preferencesManager = prefs,
            projectRepository = projRepo,
            configStore = configStore
        )

        val result = coordinator.runBackupNow()
        val nextRun = BackupWorkScheduler.calculateNextRunEpochMs(config)
        configStore.setNextScheduledEpochMs(nextRun)

        return if (result.success) {
            if (config.notifyOnSuccess) {
                val summaryText = result.snapshotSummary?.let {
                    "${it.projectCount} project(s), ${it.galleryCount} media item(s) backed up safely."
                } ?: "CTECS backup completed successfully."
                BackupWorkScheduler.postBackupNotification(
                    applicationContext,
                    "CTECS Backup Complete",
                    summaryText,
                    isSuccess = true
                )
            }
            Result.success()
        } else {
            val err = result.errorMessage ?: "Automatic backup encountered an error."
            if (config.notifyOnFailure) {
                BackupWorkScheduler.postBackupNotification(
                    applicationContext,
                    "CTECS Backup Failed",
                    err,
                    isSuccess = false
                )
            }
            if (config.autoRetryOnFailure && runAttemptCount < 3) {
                Result.retry()
            } else {
                Result.failure()
            }
        }
    }
}
