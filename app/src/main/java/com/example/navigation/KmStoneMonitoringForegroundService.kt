package com.example.navigation

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.PreferencesManager
import com.example.geo.ChainageMatcher
import com.example.location.LocationState
import com.example.location.LocationStatus
import com.example.model.ChainageAlarmSettings
import com.example.model.KmStoneAlertSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Formatted notification payload for the dedicated KM Stone Monitoring Foreground Service.
 */
data class KmStoneMonitoringNotificationContent(
    val title: String,
    val contentText: String,
    val expandedText: String,
    val subText: String
)

private data class KmStoneMonitoringRenderSignature(
    val content: KmStoneMonitoringNotificationContent,
    val showOnLockScreen: Boolean
)

private data class MonitoringLoopState(
    val telemetry: Triple<LockScreenNavUiState, LocationState, Boolean>?,
    val alertCfg: KmStoneAlertSettings,
    val alarmCfg: ChainageAlarmSettings,
    val lastEvent: KmStoneAlertEvent?
)

/**
 * Pure, testable formatter for the persistent KM Stone Monitoring notification.
 * Includes:
 * - KM Stone Monitoring active status
 * - Current chainage
 * - LHS / RHS direction
 * - Next KM Stone chainage & distance remaining
 * - GPS tracking status
 * - Current speed when valid
 */
object KmStoneMonitoringNotificationFormatter {

    fun resolveGpsStatusLabel(locationState: LocationState?, isLiveValid: Boolean): String {
        return when {
            locationState == null -> "GPS Acquiring"
            locationState.status == LocationStatus.PERMISSION_DENIED -> "GPS Permission Needed"
            locationState.status == LocationStatus.DISABLED -> "GPS Off"
            locationState.status == LocationStatus.POOR_ACCURACY ->
                "GPS Weak ±${locationState.accuracy.toInt()} m"
            locationState.point == null -> "GPS Acquiring"
            !locationState.isUsable || locationState.accuracy > 30f ->
                "GPS Weak ±${locationState.accuracy.toInt()} m"
            isLiveValid -> "GPS Live ±${locationState.accuracy.toInt()} m"
            else -> "GPS Active"
        }
    }

    fun format(
        navState: LockScreenNavUiState,
        locationState: LocationState?,
        lastEvent: KmStoneAlertEvent? = null,
        conservingPower: Boolean = false,
        chainageAlarmOnly: Boolean = false
    ): KmStoneMonitoringNotificationContent {
        val validChainage = navState.chainageText.isNotBlank() && navState.chainageText != "--+---"
        val gpsLabel = resolveGpsStatusLabel(locationState, navState.isLiveGpsValid)
        val headerPrefix = if (chainageAlarmOnly) "Chainage Alarm" else "KM Stone Monitoring"

        val title = buildString {
            append(headerPrefix)
            if (validChainage) {
                append(" · CH ${navState.chainageText}")
                if (!navState.reliableSide.isNullOrBlank()) {
                    append(" ${navState.reliableSide}")
                }
            } else if (!navState.hasRouteData) {
                append(" · No Route")
            } else {
                append(" · $gpsLabel")
            }
        }

        // Minimal, compact single-line telemetry summary
        val compactParts = mutableListOf<String>()
        if (!navState.nextMarkerLabel.isNullOrBlank()) {
            val distSuffix = navState.distanceToNextText?.let { " · $it" }.orEmpty()
            compactParts.add("${navState.nextMarkerLabel}$distSuffix")
        } else if (!validChainage) {
            compactParts.add(navState.directionInstruction)
        }
        if (navState.speedKmh != null && navState.isLiveGpsValid) {
            compactParts.add("${navState.speedKmh} km/h")
        }
        compactParts.add(gpsLabel)
        val contentText = compactParts.joinToString(" · ")

        val expandedLines = mutableListOf<String>()
        if (!navState.nextMarkerLabel.isNullOrBlank()) {
            val distText = navState.distanceToNextText ?: "--"
            expandedLines.add("${navState.nextMarkerLabel} · Remaining: $distText")
        }
        expandedLines.add(
            buildString {
                append("Current Chainage: ")
                append(if (validChainage) navState.chainageText else "Acquiring…")
                if (!navState.reliableSide.isNullOrBlank()) {
                    append(" (${navState.reliableSide}")
                    if (navState.directionArrow.isNotBlank()) append(" ${navState.directionArrow}")
                    if (navState.isDirectionManual) append(" · Manual")
                    append(")")
                } else if (validChainage) {
                    append(" (${navState.directionState.shortLabel})")
                }
            }
        )
        val speedPart = if (navState.speedKmh != null && navState.isLiveGpsValid) "${navState.speedKmh} km/h" else "-- km/h"
        expandedLines.add(
            buildString {
                append("$speedPart · $gpsLabel")
                if (conservingPower) append(" · Battery Saver")
            }
        )
        if (lastEvent != null) {
            val prefix = if (lastEvent.kind == KmStoneAlertKind.ARRIVAL) "Arrived" else "Approaching"
            val sidePart = lastEvent.directionSide.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
            expandedLines.add("$prefix: KM ${lastEvent.stoneFormattedChainage}$sidePart")
        }
        if (!navState.roadOrStretchName.isNullOrBlank()) {
            expandedLines.add(navState.roadOrStretchName)
        } else if (!navState.hasRouteData) {
            expandedLines.add("Load a KMZ/KML route to track KM Stones")
        }

        val subText = if (navState.isLiveGpsValid) gpsLabel else "Waiting for GPS"

        return KmStoneMonitoringNotificationContent(
            title = title,
            contentText = contentText,
            expandedText = expandedLines.joinToString("\n"),
            subText = subText
        )
    }
}

/**
 * Dedicated Android Location Foreground Service for continuous KM Stone arrival monitoring.
 *
 * Architecture guarantees:
 * - Reuses the single shared [CtecsNavigationTelemetryHub.getOrCreateLocationTracker] and
 *   [CtecsNavigationTelemetryHub.sharedKmStoneDetector] (zero duplicate GPS listeners or engines).
 * - Maintains an in-place, silent, expandable persistent monitoring notification (stable ID 4110).
 * - Immediately dispatches high-priority KM Stone Arrival / Advance Warning notifications via
 *   [KmStoneAlertFeedbackManager] without delay even when conserving UI/notification redraws.
 * - Handles process recreation (`START_STICKY` + `ensureInitialized`), GPS loss/recovery,
 *   permission changes, Android 12+ background FGS restrictions, and safe teardown when disabled.
 */
class KmStoneMonitoringForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val navResolver = LockScreenNavStateResolver()
    private var collectorJob: Job? = null
    private var lastSignature: KmStoneMonitoringRenderSignature? = null
    private var lastNotificationPostMs: Long = 0L
    private var lastAnnouncedSide: String? = null
    private var lastGpsUsableForVoice: Boolean? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        CtecsNavigationTelemetryHub.ensureInitialized(applicationContext)
        com.example.voice.CtecsVoiceManager.ensureInitialized(
            applicationContext,
            CtecsNavigationTelemetryHub.globalVoiceSettings.value
        )
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        CtecsNavigationTelemetryHub.ensureInitialized(applicationContext)

        if (intent?.action == ACTION_STOP_MONITORING) {
            serviceScope.launch {
                try {
                    val pm = PreferencesManager(applicationContext)
                    val current = CtecsNavigationTelemetryHub.kmStoneAlertSettings.value
                    if (current.backgroundMonitoringEnabled) {
                        val updated = current.copy(backgroundMonitoringEnabled = false)
                        CtecsNavigationTelemetryHub.updateTelemetry(kmStoneAlertSettings = updated)
                        pm.updateKmStoneAlertSettings(updated)
                    }
                    val currentAlarms = CtecsNavigationTelemetryHub.chainageAlarmSettings.value
                    if (currentAlarms.backgroundMonitoringEnabled) {
                        val updatedAlarms = currentAlarms.copy(backgroundMonitoringEnabled = false)
                        CtecsNavigationTelemetryHub.updateTelemetry(chainageAlarmSettings = updatedAlarms)
                        pm.updateChainageAlarmSettings(updatedAlarms)
                    }
                } catch (_: Exception) {}
            }
            stopMonitoringService()
            return START_NOT_STICKY
        }

        if (!hasLocationPermission(this)) {
            CtecsNavigationTelemetryHub.setKmStoneServiceRunning(
                running = false,
                note = "Location permission required for KM Stone monitoring"
            )
            safelyAbortForegroundStart()
            return START_NOT_STICKY
        }

        val settings = CtecsNavigationTelemetryHub.kmStoneAlertSettings.value
        val alarmSettings = CtecsNavigationTelemetryHub.chainageAlarmSettings.value
        val hasRoute = CtecsNavigationTelemetryHub.activeRoute.value != null
        val isRestartAfterProcessDeath = intent == null
        val isBootResume = intent?.action == ACTION_BOOT_RESUME_MONITORING
        // When recreated by Android after process death (`intent == null`) or boot recovery,
        // keep running if user still has monitoring + non-dismissed active alarms enabled.
        val allowRun = if (isRestartAfterProcessDeath || isBootResume) {
            (settings.enabled && settings.backgroundMonitoringEnabled && settings.persistentNotificationEnabled) ||
                (alarmSettings.hasActiveEnabledAlarms && alarmSettings.backgroundMonitoringEnabled)
        } else {
            shouldServiceStayActive(settings, alarmSettings, hasRoute)
        }

        if (!allowRun) {
            safelyAbortForegroundStart()
            return START_NOT_STICKY
        }

        val tracker = CtecsNavigationTelemetryHub.getOrCreateLocationTracker(applicationContext)
        val notification = try {
            val initialNavState = navResolver.resolve(
                locationState = tracker.locationState.value,
                matchResult = CtecsNavigationTelemetryHub.matchResult.value,
                routeData = CtecsNavigationTelemetryHub.activeRoute.value,
                projectProfile = CtecsNavigationTelemetryHub.projectProfile.value,
                locationName = CtecsNavigationTelemetryHub.locationName.value,
                is24HourFormat = CtecsNavigationTelemetryHub.is24HourFormat.value
            )
            val powerState = DevicePowerThermalMonitor.snapshot(applicationContext)
            val chainageAlarmOnly = !settings.shouldRunBackgroundForegroundService(hasRoute) &&
                alarmSettings.shouldRunBackgroundMonitoring(hasRoute)
            val initialContent = KmStoneMonitoringNotificationFormatter.format(
                navState = initialNavState,
                locationState = tracker.locationState.value,
                lastEvent = CtecsNavigationTelemetryHub.lastKmStoneEvent.value,
                conservingPower = powerState.shouldConserveUiResources,
                chainageAlarmOnly = chainageAlarmOnly
            )
            val initialSig = KmStoneMonitoringRenderSignature(
                content = initialContent,
                showOnLockScreen = settings.lockScreenNotificationsEnabled
            )
            buildMonitoringNotification(initialContent, settings).also {
                lastSignature = initialSig
            }
        } catch (t: Throwable) {
            android.util.Log.e("KmStoneMonitorSvc", "Failed building monitoring notification; using fallback", t)
            buildMinimalFallbackNotification()
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            lastNotificationPostMs = System.currentTimeMillis()
        } catch (se: SecurityException) {
            android.util.Log.e("KmStoneMonitorSvc", "SecurityException starting location FGS", se)
            CtecsNavigationTelemetryHub.setKmStoneServiceRunning(
                running = false,
                note = "Location foreground service denied: ${se.message ?: "permission required"}"
            )
            stopSelf()
            return START_NOT_STICKY
        } catch (e: Exception) {
            android.util.Log.e("KmStoneMonitorSvc", "Failed starting location FGS", e)
            CtecsNavigationTelemetryHub.setKmStoneServiceRunning(
                running = false,
                note = e.message ?: "Unable to start KM Stone foreground service"
            )
            stopSelf()
            return START_NOT_STICKY
        }

        // Reuse the single shared LocationTracker instance (never registers a second GPS listener)
        tracker.startTracking()
        CtecsNavigationTelemetryHub.setKmStoneServiceRunning(running = true, note = null)
        startMonitoringLoop()

        return START_STICKY
    }

    private fun startMonitoringLoop() {
        if (collectorJob?.isActive == true) return
        val tracker = CtecsNavigationTelemetryHub.getOrCreateLocationTracker(applicationContext)
        collectorJob = serviceScope.launch {
            val telemetryFlow = combine(
                tracker.locationState,
                CtecsNavigationTelemetryHub.matchResult,
                CtecsNavigationTelemetryHub.activeRoute,
                CtecsNavigationTelemetryHub.projectProfile,
                CtecsNavigationTelemetryHub.locationName
            ) { loc, match, route, profile, locName ->
                // Check runtime permission revocation gracefully
                if (!hasLocationPermission(applicationContext)) {
                    CtecsNavigationTelemetryHub.setKmStoneServiceRunning(
                        running = false,
                        note = "Location permission revoked"
                    )
                    stopMonitoringService()
                    return@combine null
                }

                // Fallback geometric matching only if hub has no live match yet (e.g. cold service recovery)
                val effectiveMatch = if (match.chainage == null && route != null && loc.point != null && loc.isUsable) {
                    val rawRecovered = ChainageMatcher.match(
                        gpsPoint = loc.point,
                        gpsAccuracy = loc.accuracy,
                        bearing = loc.bearing,
                        routeData = route,
                        previousResult = match,
                        fixTimeMs = loc.lastFixTime
                    )
                    val calibratedRecovered = com.example.geo.KmzCalibrationEngine.applyCalibrationToMatchResult(
                        kmzMatch = rawRecovered,
                        routeData = route,
                        calibrations = CtecsNavigationTelemetryHub.kmzCalibrations.value
                    )
                    val dirPrefs = CtecsNavigationTelemetryHub.directionPreferences.value
                    val recoveredDir = CtecsNavigationTelemetryHub.sharedDirectionManager.evaluate(
                        locationState = loc,
                        matchResult = calibratedRecovered,
                        routeData = route,
                        preferences = dirPrefs
                    )
                    if (recoveredDir.autoReactivatedReason != null ||
                        (!recoveredDir.isManualOverride && dirPrefs.controlMode == com.example.model.DirectionControlMode.MANUAL_OVERRIDE)
                    ) {
                        val autoPrefs = dirPrefs.copy(
                            controlMode = com.example.model.DirectionControlMode.AUTO,
                            manualOverrideSide = null,
                            manualSelectedAtMs = 0L
                        )
                        CtecsNavigationTelemetryHub.updateTelemetry(
                            directionState = recoveredDir,
                            directionPreferences = autoPrefs
                        )
                    } else {
                        CtecsNavigationTelemetryHub.updateTelemetry(directionState = recoveredDir)
                    }
                    calibratedRecovered.copy(
                        detectedSide = recoveredDir.confirmedSide ?: "Unknown",
                        smartDirectionState = recoveredDir
                    )
                } else {
                    match
                }

                // Evaluate KM Stone arrivals & Chainage Alarms immediately (independent of UI rendering or power-save throttling)
                val alertCfg = CtecsNavigationTelemetryHub.kmStoneAlertSettings.value
                val isRec = CtecsNavigationTelemetryHub.isCameraOrSurveyRecording.value
                val events = CtecsNavigationTelemetryHub.sharedKmStoneDetector.evaluate(
                    locationState = loc,
                    matchResult = effectiveMatch,
                    routeData = route,
                    projectRoadSide = profile.roadSide,
                    settings = alertCfg,
                    smartDirectionState = effectiveMatch.smartDirectionState
                )
                if (events.isNotEmpty()) {
                    events.forEach { evt ->
                        CtecsNavigationTelemetryHub.recordKmStoneAlertEvent(evt)
                        KmStoneAlertFeedbackManager.dispatchAlert(
                            context = applicationContext,
                            event = evt,
                            settings = alertCfg,
                            isRecordingActive = isRec
                        )
                    }
                }

                val alarmCfg = CtecsNavigationTelemetryHub.chainageAlarmSettings.value
                val alarmEvents = CtecsNavigationTelemetryHub.sharedChainageAlarmEngine.evaluate(
                    locationState = loc,
                    matchResult = effectiveMatch,
                    routeData = route,
                    projectRoadSide = profile.roadSide,
                    settings = alarmCfg,
                    smartDirectionState = effectiveMatch.smartDirectionState
                )
                if (alarmEvents.isNotEmpty()) {
                    alarmEvents.forEach { evt ->
                        val latestSettings = CtecsNavigationTelemetryHub.chainageAlarmSettings.value
                        val liveItem = latestSettings.alarms.firstOrNull { it.id == evt.alarm.id }
                        if (liveItem != null && (!liveItem.isEligibleForMonitoring() || liveItem.isSnoozed(evt.timestampMs))) {
                            return@forEach
                        }
                        val optimisticSettings = latestSettings.withAlarmMilestoneProgress(
                            alarmId = evt.alarm.id,
                            currentChainageMetres = evt.currentChainageMetres,
                            milestoneMetres = evt.milestoneChainageMetres,
                            nextMilestoneMetres = evt.nextMilestoneMetres,
                            isArrival = evt.isArrival,
                            remainingStageMetres = evt.stageMetres,
                            nowMs = evt.timestampMs
                        )
                        CtecsNavigationTelemetryHub.updateTelemetry(chainageAlarmSettings = optimisticSettings)
                        CtecsNavigationTelemetryHub.recordChainageAlarmEvent(evt)
                        runCatching {
                            ChainageAlarmFeedbackManager.dispatchTrigger(
                                context = applicationContext,
                                event = evt,
                                settings = optimisticSettings,
                                isRecordingActive = isRec
                            )
                        }.onFailure {
                            android.util.Log.e("KmStoneMonitorSvc", "Chainage alarm dispatch failed", it)
                        }
                        serviceScope.launch(Dispatchers.IO) {
                            runCatching {
                                ChainageAlarmFeedbackManager.markAlarmTriggered(applicationContext, evt)
                            }.onFailure {
                                android.util.Log.e("KmStoneMonitorSvc", "Failed persisting triggered alarm", it)
                            }
                        }
                    }
                }

                val uiState = navResolver.resolve(
                    locationState = loc,
                    matchResult = effectiveMatch,
                    routeData = route,
                    projectProfile = profile,
                    locationName = locName,
                    is24HourFormat = CtecsNavigationTelemetryHub.is24HourFormat.value
                )
                if (route != null && !isRec) {
                    val isUsableNow = loc.point != null && loc.isUsable
                    val prevGps = lastGpsUsableForVoice
                    if (prevGps != null && prevGps != isUsableNow) {
                        com.example.voice.CtecsVoiceManager.announce(
                            context = applicationContext,
                            request = com.example.model.VoiceAnnouncementRequest(
                                text = com.example.model.VoiceAnnouncementFormatter.formatGpsSignalAlert(
                                    acquired = isUsableNow,
                                    accuracyMetres = loc.accuracy?.toInt()
                                ),
                                priority = com.example.model.VoicePriority.NAVIGATION,
                                sourceModule = "navigation_gps",
                                dedupKey = "gps_usable_$isUsableNow",
                                cooldownMs = 15_000L,
                                replaceCategoryKey = "gps_status"
                            )
                        )
                    }
                    lastGpsUsableForVoice = isUsableNow

                    val confirmedSide = uiState.reliableSide?.trim()?.uppercase()
                        ?.takeIf { it == "LHS" || it == "RHS" }
                    val prevSide = lastAnnouncedSide
                    if (confirmedSide != null && prevSide != null && prevSide != confirmedSide) {
                        com.example.voice.CtecsVoiceManager.announce(
                            context = applicationContext,
                            request = com.example.model.VoiceAnnouncementRequest(
                                text = com.example.model.VoiceAnnouncementFormatter.formatDirectionChange(
                                    newSide = confirmedSide,
                                    currentChainage = uiState.chainageText
                                ),
                                priority = com.example.model.VoicePriority.NAVIGATION,
                                sourceModule = "navigation_direction",
                                dedupKey = "nav_side_$confirmedSide",
                                cooldownMs = 20_000L,
                                replaceCategoryKey = "nav_direction",
                                gpsTimestampMs = loc.lastFixTime
                            )
                        )
                    }
                    if (confirmedSide != null) {
                        lastAnnouncedSide = confirmedSide
                    }
                }
                Triple(uiState, loc, route != null)
            }

            combine(
                telemetryFlow,
                CtecsNavigationTelemetryHub.kmStoneAlertSettings,
                CtecsNavigationTelemetryHub.chainageAlarmSettings,
                CtecsNavigationTelemetryHub.lastKmStoneEvent
            ) { telemetry, alertCfg, alarmCfg, lastEvent ->
                MonitoringLoopState(telemetry, alertCfg, alarmCfg, lastEvent)
            }.collect { loopState ->
                val telemetry = loopState.telemetry ?: return@collect
                val alertCfg = loopState.alertCfg
                val alarmCfg = loopState.alarmCfg
                val lastEvent = loopState.lastEvent
                val (uiState, locState, hasRoute) = telemetry

                if (!shouldServiceStayActive(alertCfg, alarmCfg, hasRoute)) {
                    stopMonitoringService()
                    return@collect
                }

                val powerState = DevicePowerThermalMonitor.snapshot(applicationContext)
                val chainageAlarmOnly = !alertCfg.shouldRunBackgroundForegroundService(hasRoute) &&
                    alarmCfg.shouldRunBackgroundMonitoring(hasRoute)
                val content = KmStoneMonitoringNotificationFormatter.format(
                    navState = uiState,
                    locationState = locState,
                    lastEvent = lastEvent,
                    conservingPower = powerState.shouldConserveUiResources,
                    chainageAlarmOnly = chainageAlarmOnly
                )
                val signature = KmStoneMonitoringRenderSignature(
                    content = content,
                    showOnLockScreen = alertCfg.lockScreenNotificationsEnabled
                )
                val previous = lastSignature
                if (signature == previous) return@collect

                val nowMs = System.currentTimeMillis()
                val minIntervalMs = if (powerState.shouldConserveUiResources) {
                    POWER_SAVE_UPDATE_THROTTLE_MS
                } else {
                    NORMAL_UPDATE_THROTTLE_MS
                }
                val isCriticalChange = previous == null ||
                    previous.content.title != signature.content.title ||
                    previous.showOnLockScreen != signature.showOnLockScreen
                if (!isCriticalChange && (nowMs - lastNotificationPostMs) < minIntervalMs) {
                    return@collect
                }

                lastSignature = signature
                lastNotificationPostMs = nowMs
                postNotificationUpdate(content, alertCfg)
            }
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val existing = mgr.getNotificationChannel(NOTIFICATION_CHANNEL_ID)
            if (existing == null) {
                val channel = NotificationChannel(
                    NOTIFICATION_CHANNEL_ID,
                    "KM Stone Monitoring Service",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply {
                    description = "Persistent live chainage & KM Stone monitoring status while CTECS runs in the background"
                    setSound(null, null)
                    enableVibration(false)
                    enableLights(false)
                    setShowBadge(false)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                }
                mgr.createNotificationChannel(channel)
            }
        }
    }

    internal fun buildMonitoringNotification(
        content: KmStoneMonitoringNotificationContent,
        settings: KmStoneAlertSettings
    ): Notification {
        val isAlarmFocus = content.title.contains("Alarm", ignoreCase = true)
        val openPendingIntent = NotificationNavigationManager.createPendingIntent(
            context = this,
            request = NotificationNavigationRequest(
                notificationId = NOTIFICATION_ID,
                notificationType = if (isAlarmFocus) "chainage_alarm_monitoring" else "km_stone_monitoring",
                destination = if (isAlarmFocus) {
                    NotificationDestination.CHAINAGE_ALARM
                } else {
                    NotificationDestination.KM_STONE_ALERT
                },
                actionLabel = "open"
            ),
            requestCode = 5101
        )
        val viewAlarmPendingIntent = NotificationNavigationManager.createPendingIntent(
            context = this,
            request = NotificationNavigationRequest(
                notificationId = NOTIFICATION_ID,
                notificationType = "chainage_alarm",
                destination = NotificationDestination.CHAINAGE_ALARM,
                actionLabel = "view_alarm"
            ),
            requestCode = 5103
        )

        val stopIntent = Intent(this, KmStoneMonitoringForegroundService::class.java).apply {
            action = ACTION_STOP_MONITORING
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            5102,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val visibility = if (settings.lockScreenNotificationsEnabled) {
            NotificationCompat.VISIBILITY_PUBLIC
        } else {
            NotificationCompat.VISIBILITY_PRIVATE
        }

        return CtecsNotificationBranding.applyBranding(
            NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID),
            this,
            CtecsNotificationBranding.BRAND_ACCENT_COLOR
        )
            .setContentTitle(content.title)
            .setContentText(content.contentText)
            .setSubText(content.subText)
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .setBigContentTitle(content.title)
                    .bigText(content.expandedText)
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setSound(null)
            .setVibrate(null)
            .setAutoCancel(false)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(visibility)
            .setContentIntent(openPendingIntent)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "View Alarm", viewAlarmPendingIntent)
            .addAction(0, "Stop", stopPendingIntent)
            .build()
    }

    private fun postNotificationUpdate(
        content: KmStoneMonitoringNotificationContent,
        settings: KmStoneAlertSettings
    ) {
        if (!hasNotificationPermission(this)) return
        try {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            mgr.notify(NOTIFICATION_ID, buildMonitoringNotification(content, settings))
        } catch (_: Exception) {}
    }

    private fun buildMinimalFallbackNotification(): Notification {
        ensureNotificationChannel()
        return CtecsNotificationBranding.applyBranding(
            NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID),
            this,
            CtecsNotificationBranding.BRAND_ACCENT_COLOR
        )
            .setContentTitle("CTECS Chainage Monitoring")
            .setContentText("Updating monitoring state…")
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun safelyAbortForegroundStart() {
        // Attempt brief promotion only if permitted so Android's startForegroundService()
        // contract doesn't trigger ForegroundServiceDidNotStartInTimeException.
        runCatching {
            val fallback = buildMinimalFallbackNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && hasLocationPermission(this)) {
                startForeground(NOTIFICATION_ID, fallback, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, fallback)
            }
        }
        stopMonitoringService()
    }

    private fun stopMonitoringService() {
        collectorJob?.cancel()
        collectorJob = null
        lastSignature = null
        CtecsNavigationTelemetryHub.setKmStoneServiceRunning(running = false, note = null)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        } catch (_: Exception) {}
        try {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            mgr?.cancel(NOTIFICATION_ID)
        } catch (_: Exception) {}
        stopSelf()
    }

    override fun onDestroy() {
        collectorJob?.cancel()
        lastSignature = null
        CtecsNavigationTelemetryHub.setKmStoneServiceRunning(running = false, note = null)
        try {
            val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            mgr?.cancel(NOTIFICATION_ID)
        } catch (_: Exception) {}
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val NOTIFICATION_CHANNEL_ID = "ctecs_km_stone_monitoring_channel"
        const val NOTIFICATION_ID = 4110
        const val ACTION_START_MONITORING = "com.example.action.START_KM_STONE_MONITORING"
        const val ACTION_STOP_MONITORING = "com.example.action.STOP_KM_STONE_MONITORING"
        const val ACTION_BOOT_RESUME_MONITORING = "com.example.action.BOOT_RESUME_KM_STONE_MONITORING"

        private const val NORMAL_UPDATE_THROTTLE_MS = 1_000L
        private const val POWER_SAVE_UPDATE_THROTTLE_MS = 3_000L

        fun shouldServiceStayActive(
            settings: KmStoneAlertSettings,
            hasActiveRoute: Boolean
        ): Boolean = settings.shouldRunBackgroundForegroundService(hasActiveRoute)

        fun shouldServiceStayActive(
            kmStoneSettings: KmStoneAlertSettings,
            chainageAlarmSettings: ChainageAlarmSettings,
            hasActiveRoute: Boolean
        ): Boolean =
            kmStoneSettings.shouldRunBackgroundForegroundService(hasActiveRoute) ||
                chainageAlarmSettings.shouldRunBackgroundMonitoring(hasActiveRoute)

        fun hasLocationPermission(context: Context): Boolean {
            val fine = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
            val coarse = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
            return fine || coarse
        }

        fun hasBackgroundLocationPermission(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return hasLocationPermission(context)
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_BACKGROUND_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        }

        fun hasNotificationPermission(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        }

        fun isBatteryOptimizationIgnored(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
            return try {
                val pm = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
                pm?.isIgnoringBatteryOptimizations(context.packageName) == true
            } catch (_: Exception) {
                false
            }
        }

        fun syncServiceState(context: Context, enabled: Boolean) {
            val appCtx = context.applicationContext
            if (!enabled) {
                try {
                    appCtx.stopService(Intent(appCtx, KmStoneMonitoringForegroundService::class.java))
                } catch (_: Exception) {}
                try {
                    val mgr = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                    mgr?.cancel(NOTIFICATION_ID)
                } catch (_: Exception) {}
                CtecsNavigationTelemetryHub.setKmStoneServiceRunning(running = false, note = null)
                return
            }

            if (!hasLocationPermission(appCtx)) {
                CtecsNavigationTelemetryHub.setKmStoneServiceRunning(
                    running = false,
                    note = "Grant location permission to start KM Stone monitoring"
                )
                return
            }

            // Avoid duplicate startForegroundService() calls when already running
            if (CtecsNavigationTelemetryHub.isKmStoneServiceRunning.value) {
                return
            }

            val startIntent = Intent(appCtx, KmStoneMonitoringForegroundService::class.java).apply {
                action = ACTION_START_MONITORING
            }
            try {
                ContextCompat.startForegroundService(appCtx, startIntent)
            } catch (e: Exception) {
                // Handles Android 12+ ForegroundServiceStartNotAllowedException / SecurityException cleanly
                android.util.Log.e("KmStoneMonitorSvc", "Unable to start monitoring FGS", e)
                CtecsNavigationTelemetryHub.setKmStoneServiceRunning(
                    running = false,
                    note = e.message ?: "Foreground service unavailable while app is restricted"
                )
            }
        }

        fun syncBootRecovery(context: Context) {
            val appCtx = context.applicationContext
            if (!hasLocationPermission(appCtx)) {
                CtecsNavigationTelemetryHub.setKmStoneServiceRunning(
                    running = false,
                    note = "Grant location permission to resume Chainage Alarm monitoring"
                )
                return
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !hasBackgroundLocationPermission(appCtx)) {
                CtecsNavigationTelemetryHub.setKmStoneServiceRunning(
                    running = false,
                    note = "Open CTECS to resume Chainage Alarm monitoring"
                )
                return
            }
            val startIntent = Intent(appCtx, KmStoneMonitoringForegroundService::class.java).apply {
                action = ACTION_BOOT_RESUME_MONITORING
            }
            try {
                ContextCompat.startForegroundService(appCtx, startIntent)
            } catch (e: Exception) {
                // Respects Android 12-16 background FGS start restrictions without crashing
                android.util.Log.e("KmStoneMonitorSvc", "Boot recovery FGS blocked", e)
                CtecsNavigationTelemetryHub.setKmStoneServiceRunning(
                    running = false,
                    note = e.message ?: "Open CTECS to resume Chainage Alarm monitoring"
                )
            }
        }
    }
}
