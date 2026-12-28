package com.example

import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.example.navigation.ChainageAlarmFeedbackManager
import com.example.navigation.NotificationDestination
import com.example.navigation.NotificationNavigationManager
import com.example.navigation.NotificationNavigationRequest
import com.example.navigation.NotificationValidationResult
import com.example.update.UpdateNotificationManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NotificationNavigationAndWidgetRemovalTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        NotificationNavigationManager.resetForTest()
    }

    @Test
    fun createLaunchIntent_preservesAllStructuredPayloadFields_andGeneratesUniqueRequestCodes() {
        val alarmA = NotificationNavigationRequest(
            notificationId = 4151,
            notificationType = "target_chainage_alert",
            destination = NotificationDestination.TARGET_CHAINAGE_ALERT,
            projectId = "proj_1",
            alarmId = "alarm_a",
            chainageText = "145+000",
            actionLabel = "view_alarm",
            requestId = "req-alarm-a"
        )
        val alarmB = alarmA.copy(
            notificationId = 4152,
            alarmId = "alarm_b",
            chainageText = "150+000",
            requestId = "req-alarm-b"
        )

        val codeA = NotificationNavigationManager.computeRequestCode(alarmA)
        val codeB = NotificationNavigationManager.computeRequestCode(alarmB)
        assertNotEquals(codeA, codeB)

        val intentA = NotificationNavigationManager.createLaunchIntent(app, alarmA)
        assertEquals(NotificationNavigationManager.ACTION_NOTIFICATION_NAVIGATE, intentA.action)
        assertNotNull(intentA.data)
        assertTrue(intentA.flags and Intent.FLAG_ACTIVITY_SINGLE_TOP != 0)
        assertTrue(intentA.flags and Intent.FLAG_ACTIVITY_CLEAR_TOP != 0)

        val parsed = NotificationNavigationManager.parseIntent(intentA)
        assertNotNull(parsed)
        assertEquals(NotificationDestination.TARGET_CHAINAGE_ALERT, parsed?.destination)
        assertEquals("alarm_a", parsed?.alarmId)
        assertEquals("proj_1", parsed?.projectId)
        assertEquals("145+000", parsed?.chainageText)
        assertEquals("view_alarm", parsed?.actionLabel)
        assertEquals("req-alarm-a", parsed?.requestId)
    }

    @Test
    fun submitFromIntent_deduplicatesRepeatedRequestIds_andClearsExtras() {
        val req = NotificationNavigationRequest(
            notificationId = 41001,
            notificationType = "app_update_available",
            destination = NotificationDestination.APP_UPDATE_AVAILABLE,
            actionLabel = "check_update",
            requestId = "dup-test-1"
        )
        val intent = NotificationNavigationManager.createLaunchIntent(app, req)

        assertTrue(NotificationNavigationManager.submitFromIntent(intent))
        assertEquals(req.requestId, NotificationNavigationManager.pendingRequest.value?.requestId)
        // Intent extras must be cleared after submission
        assertNull(NotificationNavigationManager.parseIntent(intent))

        // Duplicate delivery with same requestId is ignored
        val duplicateIntent = NotificationNavigationManager.createLaunchIntent(app, req)
        assertFalse(NotificationNavigationManager.submitFromIntent(duplicateIntent))

        NotificationNavigationManager.consumePendingRequest(req.requestId)
        assertNull(NotificationNavigationManager.pendingRequest.value)
    }

    @Test
    fun parseIntent_supportsLegacyUpdateAndChainageAlarmExtras() {
        val legacyUpdate = Intent(app, MainActivity::class.java).apply {
            putExtra(UpdateNotificationManager.EXTRA_OPEN_UPDATE_DETAILS, true)
            putExtra(UpdateNotificationManager.EXTRA_OPEN_UPDATE_SETTINGS, true)
        }
        val parsedUpdate = NotificationNavigationManager.parseIntent(legacyUpdate)
        assertEquals(NotificationDestination.APP_UPDATE_AVAILABLE, parsedUpdate?.destination)

        val legacyAlarm = Intent(app, MainActivity::class.java).apply {
            putExtra(ChainageAlarmFeedbackManager.EXTRA_OPEN_CHAINAGE_ALARM, true)
            putExtra(ChainageAlarmFeedbackManager.EXTRA_ALARM_ID, "legacy_42")
        }
        val parsedAlarm = NotificationNavigationManager.parseIntent(legacyAlarm)
        assertEquals(NotificationDestination.TARGET_CHAINAGE_ALERT, parsedAlarm?.destination)
        assertEquals("legacy_42", parsedAlarm?.alarmId)
    }

    @Test
    fun validateRequest_handlesDeletedProjectsMissingAlarmsExpiredSurveysAndMissingFiles() {
        val deletedProjectReq = NotificationNavigationRequest(
            notificationId = 1,
            notificationType = "project_details",
            destination = NotificationDestination.PROJECT_DETAILS,
            projectId = "deleted_proj"
        )
        val projResult = NotificationNavigationManager.validateRequest(
            request = deletedProjectReq,
            existingProjectIds = setOf("proj_live"),
            existingAlarmIds = emptySet(),
            activeSurveySessionId = null
        )
        assertTrue(projResult is NotificationValidationResult.Fallback)
        assertNull((projResult as NotificationValidationResult.Fallback).fallbackDestination)

        val validProjectResult = NotificationNavigationManager.validateRequest(
            request = deletedProjectReq.copy(projectId = "proj_live"),
            existingProjectIds = setOf("proj_live"),
            existingAlarmIds = emptySet(),
            activeSurveySessionId = null
        )
        assertTrue(validProjectResult is NotificationValidationResult.Valid)

        val missingAlarmReq = NotificationNavigationRequest(
            notificationId = 2,
            notificationType = "target_chainage_alert",
            destination = NotificationDestination.TARGET_CHAINAGE_ALERT,
            alarmId = "gone_alarm"
        )
        val alarmResult = NotificationNavigationManager.validateRequest(
            request = missingAlarmReq,
            existingProjectIds = emptySet(),
            existingAlarmIds = setOf("alarm_1"),
            activeSurveySessionId = null
        )
        assertTrue(alarmResult is NotificationValidationResult.Fallback)
        assertEquals(
            NotificationDestination.CHAINAGE_ALARM,
            (alarmResult as NotificationValidationResult.Fallback).fallbackDestination
        )

        val missingApkReq = NotificationNavigationRequest(
            notificationId = 3,
            notificationType = "download_complete",
            destination = NotificationDestination.DOWNLOAD_COMPLETE,
            filePath = "/tmp/nonexistent_update.apk"
        )
        val apkResult = NotificationNavigationManager.validateRequest(
            request = missingApkReq,
            existingProjectIds = emptySet(),
            existingAlarmIds = emptySet(),
            activeSurveySessionId = null,
            fileExistsChecker = { false }
        )
        assertTrue(apkResult is NotificationValidationResult.Fallback)
        assertEquals(
            NotificationDestination.UPDATE_SETTINGS,
            (apkResult as NotificationValidationResult.Fallback).fallbackDestination
        )

        val expiredSurveyReq = NotificationNavigationRequest(
            notificationId = 4,
            notificationType = "survey_active",
            destination = NotificationDestination.SURVEY_ACTIVE,
            surveySessionId = "old_session"
        )
        val surveyResult = NotificationNavigationManager.validateRequest(
            request = expiredSurveyReq,
            existingProjectIds = emptySet(),
            existingAlarmIds = emptySet(),
            activeSurveySessionId = "current_session"
        )
        assertTrue(surveyResult is NotificationValidationResult.Fallback)
    }

    @Test
    fun widgetReceivers_areCompletelyRemovedFromPackageManager() {
        val widgetIntent = Intent("android.appwidget.action.APPWIDGET_UPDATE").apply {
            `package` = app.packageName
        }
        val receivers = app.packageManager.queryBroadcastReceivers(widgetIntent, 0)
        assertTrue("No AppWidgetProvider receivers should remain registered", receivers.isEmpty())
    }
}
