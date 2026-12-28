package com.example.navigation

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.UUID
import kotlin.math.abs

/**
 * Strongly-typed in-app destination resolved when the user taps any CTECS notification
 * or notification action button.
 */
enum class NotificationDestination(val wireValue: String) {
    CHAINAGE_ALARM("chainage_alarm"),
    TARGET_CHAINAGE_ALERT("target_chainage_alert"),
    GPS_LOCATION_ALERT("gps_location_alert"),
    SURVEY_ACTIVE("survey_active"),
    SURVEY_SAVED("survey_saved"),
    CAMERA("camera"),
    GALLERY("gallery"),
    NAVIGATION("navigation"),
    PROJECT_DETAILS("project_details"),
    APP_UPDATE_AVAILABLE("app_update_available"),
    DOWNLOAD_COMPLETE("download_complete"),
    UPDATE_SETTINGS("update_settings"),
    VOICE_SYSTEM_ALERT("voice_system_alert"),
    WEATHER_ALERT("weather_alert"),
    BACKUP_RESTORE("backup_restore"),
    KM_STONE_ALERT("km_stone_alert"),
    GENERAL("general");

    companion object {
        fun fromWireValue(raw: String?): NotificationDestination {
            if (raw.isNullOrBlank()) return GENERAL
            return entries.firstOrNull { it.wireValue.equals(raw.trim(), ignoreCase = true) } ?: GENERAL
        }
    }
}

/**
 * Structured payload attached to every CTECS notification tap / action [PendingIntent].
 */
data class NotificationNavigationRequest(
    val notificationId: Int,
    val notificationType: String,
    val destination: NotificationDestination,
    val projectId: String? = null,
    val alarmId: String? = null,
    val surveySessionId: String? = null,
    val chainageText: String? = null,
    val filePath: String? = null,
    val actionLabel: String? = null,
    val requestId: String = UUID.randomUUID().toString(),
    val timestampMs: Long = System.currentTimeMillis()
)

/**
 * Outcome of validating a [NotificationNavigationRequest] against live app state.
 */
sealed class NotificationValidationResult {
    data class Valid(
        val destination: NotificationDestination,
        val projectId: String? = null,
        val alarmId: String? = null,
        val surveySessionId: String? = null,
        val filePath: String? = null,
        val chainageText: String? = null
    ) : NotificationValidationResult()

    data class Fallback(
        val fallbackDestination: NotificationDestination?,
        val message: String
    ) : NotificationValidationResult()
}

/**
 * Centralized notification deep-link and dynamic navigation manager for CTECS.
 *
 * Ensures every notification carries structured context, builds collision-free immutable
 * [PendingIntent]s for cold start / background / lock-screen / multi-notification scenarios,
 * deduplicates repeated deliveries, and validates referenced entities before navigating.
 */
object NotificationNavigationManager {
    const val ACTION_NOTIFICATION_NAVIGATE = "com.example.action.NOTIFICATION_NAVIGATE"

    const val EXTRA_REQUEST_ID = "com.example.notify.EXTRA_REQUEST_ID"
    const val EXTRA_NOTIFICATION_ID = "com.example.notify.EXTRA_NOTIFICATION_ID"
    const val EXTRA_NOTIFICATION_TYPE = "com.example.notify.EXTRA_NOTIFICATION_TYPE"
    const val EXTRA_DESTINATION = "com.example.notify.EXTRA_DESTINATION"
    const val EXTRA_PROJECT_ID = "com.example.notify.EXTRA_PROJECT_ID"
    const val EXTRA_ALARM_ID = "com.example.notify.EXTRA_ALARM_ID"
    const val EXTRA_SURVEY_SESSION_ID = "com.example.notify.EXTRA_SURVEY_SESSION_ID"
    const val EXTRA_CHAINAGE_TEXT = "com.example.notify.EXTRA_CHAINAGE_TEXT"
    const val EXTRA_FILE_PATH = "com.example.notify.EXTRA_FILE_PATH"
    const val EXTRA_ACTION_LABEL = "com.example.notify.EXTRA_ACTION_LABEL"
    const val EXTRA_TIMESTAMP_MS = "com.example.notify.EXTRA_TIMESTAMP_MS"

    private const val MAX_REMEMBERED_REQUEST_IDS = 64

    private val lock = Any()
    private val handledRequestIds = LinkedHashSet<String>()

    private val _pendingRequest = MutableStateFlow<NotificationNavigationRequest?>(null)
    val pendingRequest: StateFlow<NotificationNavigationRequest?> = _pendingRequest.asStateFlow()

    /**
     * Computes a deterministic, collision-resistant PendingIntent requestCode from the
     * notification identity and action label so simultaneous notifications never overwrite
     * each other's extras.
     */
    fun computeRequestCode(request: NotificationNavigationRequest): Int {
        val key = "${request.destination.wireValue}|${request.notificationId}|${request.actionLabel.orEmpty()}|${request.alarmId.orEmpty()}|${request.projectId.orEmpty()}|${request.surveySessionId.orEmpty()}"
        return (abs(key.hashCode()) and 0x3FFFFFFF).coerceAtLeast(1)
    }

    /**
     * Builds an explicit single-top [Intent] carrying all structured navigation metadata.
     * Assigns a unique data URI per notification + action so Android keeps separate
     * PendingIntents distinct even for multiple concurrent alerts of the same type.
     */
    fun createLaunchIntent(
        context: Context,
        request: NotificationNavigationRequest
    ): Intent {
        val uriBuilder = Uri.Builder()
            .scheme("ctecs")
            .authority("notify")
            .appendPath(request.destination.wireValue)
            .appendPath(request.notificationId.toString())
            .appendPath(request.actionLabel?.ifBlank { "open" } ?: "open")
        if (!request.alarmId.isNullOrBlank()) {
            uriBuilder.appendQueryParameter("alarm", request.alarmId)
        }
        if (!request.projectId.isNullOrBlank()) {
            uriBuilder.appendQueryParameter("project", request.projectId)
        }
        if (!request.surveySessionId.isNullOrBlank()) {
            uriBuilder.appendQueryParameter("survey", request.surveySessionId)
        }
        return Intent(context, MainActivity::class.java).apply {
            action = ACTION_NOTIFICATION_NAVIGATE
            data = uriBuilder.build()
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_REQUEST_ID, request.requestId)
            putExtra(EXTRA_NOTIFICATION_ID, request.notificationId)
            putExtra(EXTRA_NOTIFICATION_TYPE, request.notificationType)
            putExtra(EXTRA_DESTINATION, request.destination.wireValue)
            request.projectId?.takeIf { it.isNotBlank() }?.let { putExtra(EXTRA_PROJECT_ID, it) }
            request.alarmId?.takeIf { it.isNotBlank() }?.let { putExtra(EXTRA_ALARM_ID, it) }
            request.surveySessionId?.takeIf { it.isNotBlank() }?.let { putExtra(EXTRA_SURVEY_SESSION_ID, it) }
            request.chainageText?.takeIf { it.isNotBlank() }?.let { putExtra(EXTRA_CHAINAGE_TEXT, it) }
            request.filePath?.takeIf { it.isNotBlank() }?.let { putExtra(EXTRA_FILE_PATH, it) }
            request.actionLabel?.takeIf { it.isNotBlank() }?.let { putExtra(EXTRA_ACTION_LABEL, it) }
            putExtra(EXTRA_TIMESTAMP_MS, request.timestampMs)
        }
    }

    /**
     * Builds an immutable [PendingIntent] targeting [MainActivity] for any notification tap or action.
     */
    fun createPendingIntent(
        context: Context,
        request: NotificationNavigationRequest,
        requestCode: Int = computeRequestCode(request)
    ): PendingIntent {
        return PendingIntent.getActivity(
            context,
            requestCode,
            createLaunchIntent(context, request),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /**
     * Parses structured navigation extras from an incoming [Intent].
     * Also maps legacy extras from notifications posted prior to upgrading so existing
     * notification shade items keep opening the right screen.
     */
    fun parseIntent(intent: Intent?): NotificationNavigationRequest? {
        if (intent == null) return null

        val destRaw = intent.getStringExtra(EXTRA_DESTINATION)
        if (!destRaw.isNullOrBlank()) {
            val destination = NotificationDestination.fromWireValue(destRaw)
            val reqId = intent.getStringExtra(EXTRA_REQUEST_ID)?.takeIf { it.isNotBlank() }
                ?: "${destination.wireValue}_${intent.getIntExtra(EXTRA_NOTIFICATION_ID, 0)}_${intent.getLongExtra(EXTRA_TIMESTAMP_MS, 0L)}"
            return NotificationNavigationRequest(
                notificationId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, 0),
                notificationType = intent.getStringExtra(EXTRA_NOTIFICATION_TYPE).orEmpty()
                    .ifBlank { destination.wireValue },
                destination = destination,
                projectId = intent.getStringExtra(EXTRA_PROJECT_ID)?.takeIf { it.isNotBlank() },
                alarmId = intent.getStringExtra(EXTRA_ALARM_ID)?.takeIf { it.isNotBlank() },
                surveySessionId = intent.getStringExtra(EXTRA_SURVEY_SESSION_ID)?.takeIf { it.isNotBlank() },
                chainageText = intent.getStringExtra(EXTRA_CHAINAGE_TEXT)?.takeIf { it.isNotBlank() },
                filePath = intent.getStringExtra(EXTRA_FILE_PATH)?.takeIf { it.isNotBlank() },
                actionLabel = intent.getStringExtra(EXTRA_ACTION_LABEL)?.takeIf { it.isNotBlank() },
                requestId = reqId,
                timestampMs = intent.getLongExtra(EXTRA_TIMESTAMP_MS, System.currentTimeMillis())
            )
        }

        // Legacy fallback compatibility for notifications posted before upgrade
        val legacyUpdateDetails = intent.getBooleanExtra(
            com.example.update.UpdateNotificationManager.EXTRA_OPEN_UPDATE_DETAILS,
            false
        )
        val legacyUpdateSettings = intent.getBooleanExtra(
            com.example.update.UpdateNotificationManager.EXTRA_OPEN_UPDATE_SETTINGS,
            false
        )
        if (legacyUpdateDetails || legacyUpdateSettings) {
            return NotificationNavigationRequest(
                notificationId = if (legacyUpdateDetails) {
                    com.example.update.UpdateNotificationManager.NOTIFICATION_ID_UPDATE_AVAILABLE
                } else {
                    com.example.update.UpdateNotificationManager.NOTIFICATION_ID_DOWNLOAD
                },
                notificationType = if (legacyUpdateDetails) "app_update_available" else "update_settings",
                destination = if (legacyUpdateDetails) {
                    NotificationDestination.APP_UPDATE_AVAILABLE
                } else {
                    NotificationDestination.UPDATE_SETTINGS
                },
                requestId = "legacy_update_${if (legacyUpdateDetails) "details" else "settings"}"
            )
        }

        val legacyChainageAlarm = intent.getBooleanExtra(
            ChainageAlarmFeedbackManager.EXTRA_OPEN_CHAINAGE_ALARM,
            false
        )
        if (legacyChainageAlarm) {
            val alarmId = intent.getStringExtra(ChainageAlarmFeedbackManager.EXTRA_ALARM_ID)
                ?.takeIf { it.isNotBlank() }
            return NotificationNavigationRequest(
                notificationId = ChainageAlarmFeedbackManager.NOTIFICATION_ID_BASE,
                notificationType = if (alarmId != null) "target_chainage_alert" else "chainage_alarm",
                destination = if (alarmId != null) {
                    NotificationDestination.TARGET_CHAINAGE_ALERT
                } else {
                    NotificationDestination.CHAINAGE_ALARM
                },
                alarmId = alarmId,
                requestId = "legacy_alarm_${alarmId.orEmpty()}"
            )
        }

        return null
    }

    /**
     * Extracts and queues a notification navigation request for handling by the active UI.
     * Deduplicates repeated deliveries of the exact same [NotificationNavigationRequest.requestId].
     */
    fun submitFromIntent(intent: Intent?): Boolean {
        val request = parseIntent(intent) ?: return false
        clearIntentExtras(intent)
        return submitRequest(request)
    }

    fun submitRequest(request: NotificationNavigationRequest): Boolean {
        synchronized(lock) {
            if (handledRequestIds.contains(request.requestId)) {
                return false
            }
            handledRequestIds.add(request.requestId)
            while (handledRequestIds.size > MAX_REMEMBERED_REQUEST_IDS) {
                val first = handledRequestIds.firstOrNull() ?: break
                handledRequestIds.remove(first)
            }
            _pendingRequest.value = request
            return true
        }
    }

    fun consumePendingRequest(requestId: String) {
        synchronized(lock) {
            if (_pendingRequest.value?.requestId == requestId) {
                _pendingRequest.value = null
            }
        }
    }

    fun clearIntentExtras(intent: Intent?) {
        if (intent == null) return
        intent.removeExtra(EXTRA_REQUEST_ID)
        intent.removeExtra(EXTRA_NOTIFICATION_ID)
        intent.removeExtra(EXTRA_NOTIFICATION_TYPE)
        intent.removeExtra(EXTRA_DESTINATION)
        intent.removeExtra(EXTRA_PROJECT_ID)
        intent.removeExtra(EXTRA_ALARM_ID)
        intent.removeExtra(EXTRA_SURVEY_SESSION_ID)
        intent.removeExtra(EXTRA_CHAINAGE_TEXT)
        intent.removeExtra(EXTRA_FILE_PATH)
        intent.removeExtra(EXTRA_ACTION_LABEL)
        intent.removeExtra(EXTRA_TIMESTAMP_MS)
        intent.removeExtra(com.example.update.UpdateNotificationManager.EXTRA_OPEN_UPDATE_DETAILS)
        intent.removeExtra(com.example.update.UpdateNotificationManager.EXTRA_OPEN_UPDATE_SETTINGS)
        intent.removeExtra(ChainageAlarmFeedbackManager.EXTRA_OPEN_CHAINAGE_ALARM)
        intent.removeExtra(ChainageAlarmFeedbackManager.EXTRA_ALARM_ID)
        if (intent.action == ACTION_NOTIFICATION_NAVIGATE) {
            intent.action = null
            intent.data = null
        }
    }

    /**
     * Validates that any entity referenced by a notification still exists before navigating.
     * Never silently directs a deleted/missing target to an unrelated screen.
     */
    fun validateRequest(
        request: NotificationNavigationRequest,
        existingProjectIds: Set<String>,
        existingAlarmIds: Set<String>,
        activeSurveySessionId: String?,
        fileExistsChecker: (String) -> Boolean = { path -> runCatching { File(path).exists() }.getOrDefault(false) }
    ): NotificationValidationResult {
        return when (request.destination) {
            NotificationDestination.TARGET_CHAINAGE_ALERT -> {
                val alarmId = request.alarmId
                if (alarmId.isNullOrBlank()) {
                    NotificationValidationResult.Valid(
                        destination = NotificationDestination.CHAINAGE_ALARM,
                        chainageText = request.chainageText
                    )
                } else if (existingAlarmIds.contains(alarmId)) {
                    NotificationValidationResult.Valid(
                        destination = NotificationDestination.TARGET_CHAINAGE_ALERT,
                        alarmId = alarmId,
                        chainageText = request.chainageText
                    )
                } else {
                    NotificationValidationResult.Fallback(
                        fallbackDestination = NotificationDestination.CHAINAGE_ALARM,
                        message = "That chainage alarm is no longer available."
                    )
                }
            }

            NotificationDestination.PROJECT_DETAILS -> {
                val projectId = request.projectId
                if (projectId.isNullOrBlank()) {
                    NotificationValidationResult.Fallback(
                        fallbackDestination = null,
                        message = "Project details are unavailable for this notification."
                    )
                } else if (existingProjectIds.contains(projectId)) {
                    NotificationValidationResult.Valid(
                        destination = NotificationDestination.PROJECT_DETAILS,
                        projectId = projectId
                    )
                } else {
                    NotificationValidationResult.Fallback(
                        fallbackDestination = null,
                        message = "That project has been deleted or is no longer available."
                    )
                }
            }

            NotificationDestination.SURVEY_ACTIVE -> {
                val sessionId = request.surveySessionId
                if (!sessionId.isNullOrBlank() && activeSurveySessionId != null && activeSurveySessionId != sessionId) {
                    NotificationValidationResult.Fallback(
                        fallbackDestination = NotificationDestination.SURVEY_ACTIVE,
                        message = "The previous survey session has ended."
                    )
                } else {
                    NotificationValidationResult.Valid(
                        destination = NotificationDestination.SURVEY_ACTIVE,
                        projectId = request.projectId?.takeIf { existingProjectIds.contains(it) },
                        surveySessionId = sessionId
                    )
                }
            }

            NotificationDestination.SURVEY_SAVED -> {
                val projectId = request.projectId
                if (!projectId.isNullOrBlank() && !existingProjectIds.contains(projectId)) {
                    NotificationValidationResult.Fallback(
                        fallbackDestination = null,
                        message = "The project for this saved survey is no longer available."
                    )
                } else {
                    NotificationValidationResult.Valid(
                        destination = NotificationDestination.SURVEY_SAVED,
                        projectId = projectId,
                        surveySessionId = request.surveySessionId
                    )
                }
            }

            NotificationDestination.DOWNLOAD_COMPLETE -> {
                val path = request.filePath
                if (path.isNullOrBlank() || !fileExistsChecker(path)) {
                    NotificationValidationResult.Fallback(
                        fallbackDestination = NotificationDestination.UPDATE_SETTINGS,
                        message = "The downloaded update file is no longer available."
                    )
                } else {
                    NotificationValidationResult.Valid(
                        destination = NotificationDestination.DOWNLOAD_COMPLETE,
                        filePath = path
                    )
                }
            }

            NotificationDestination.GALLERY -> {
                val path = request.filePath
                if (!path.isNullOrBlank() && !fileExistsChecker(path)) {
                    NotificationValidationResult.Fallback(
                        fallbackDestination = NotificationDestination.GALLERY,
                        message = "That exported video file is no longer available."
                    )
                } else {
                    NotificationValidationResult.Valid(
                        destination = NotificationDestination.GALLERY,
                        filePath = path
                    )
                }
            }

            NotificationDestination.NAVIGATION -> {
                val projectId = request.projectId
                if (!projectId.isNullOrBlank() && !existingProjectIds.contains(projectId)) {
                    NotificationValidationResult.Valid(
                        destination = NotificationDestination.NAVIGATION,
                        projectId = null,
                        chainageText = request.chainageText
                    )
                } else {
                    NotificationValidationResult.Valid(
                        destination = NotificationDestination.NAVIGATION,
                        projectId = projectId,
                        chainageText = request.chainageText
                    )
                }
            }

            else -> NotificationValidationResult.Valid(
                destination = request.destination,
                projectId = request.projectId?.takeIf { existingProjectIds.contains(it) },
                alarmId = request.alarmId,
                surveySessionId = request.surveySessionId,
                filePath = request.filePath,
                chainageText = request.chainageText
            )
        }
    }

    internal fun resetForTest() {
        synchronized(lock) {
            handledRequestIds.clear()
            _pendingRequest.value = null
        }
    }
}
