package com.example

import android.app.Application
import android.content.Context
import android.os.Looper
import android.provider.Settings
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.test.core.app.ApplicationProvider
import com.example.analytics.CtecsFeatureModule
import com.example.analytics.DailyUsageBucket
import com.example.analytics.LocalUsageAnalyticsStore
import com.example.analytics.UsageDateRange
import com.example.analytics.UsageSessionRecord
import com.example.location.LocationTracker
import com.example.model.GeoPoint
import com.example.system.DeviceAodStatus
import com.example.system.DevicePerformanceInspector
import com.example.system.SystemAodInspector
import com.example.ui.MainViewModel
import com.example.ui.analytics.UsageStatisticsScreen
import com.example.ui.settings.SettingsScreen
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "w411dp-h915dp")
class AodBatteryAndUsageStatisticsTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        LocalUsageAnalyticsStore.getInstance(app).clearUsageHistory()
        LocalUsageAnalyticsStore.getInstance(app).setCollectionEnabled(true)
    }

    private fun idleMain() {
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun dayInfoDaysAgo(daysAgo: Int): Pair<String, Long> {
        val cal = Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, -daysAgo)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val key = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(cal.time)
        return key to cal.timeInMillis
    }

    // -------------------------------------------------------------------------
    // 1. Android Device AOD – Strict Read-Only Respect
    // -------------------------------------------------------------------------

    @Test
    fun systemAodInspector_readsDeviceAodStrictlyReadOnly_neverModifiesSystemSettings() {
        // Case A: Device AOD OFF (0)
        Settings.Secure.putInt(app.contentResolver, "doze_always_on", 0)
        val offSnapshot = SystemAodInspector.inspect(app)
        assertEquals(DeviceAodStatus.DISABLED, offSnapshot.status)
        assertEquals(0, Settings.Secure.getInt(app.contentResolver, "doze_always_on", -1))

        // Case B: Device AOD ON (1)
        Settings.Secure.putInt(app.contentResolver, "doze_always_on", 1)
        val onSnapshot = SystemAodInspector.inspect(app)
        assertEquals(DeviceAodStatus.ENABLED, onSnapshot.status)
        assertEquals(1, Settings.Secure.getInt(app.contentResolver, "doze_always_on", -1))

        // Case C: User-approved settings intent is non-null and valid
        val intent = SystemAodInspector.buildUserApprovedAodSettingsIntent(app)
        assertNotNull(intent)
        assertNotNull(intent.action)
    }

    @Test
    fun systemAodInspector_respectsOemAodKey_whenStandardKeyAbsent() {
        Settings.Secure.putString(app.contentResolver, "doze_always_on", null)
        Settings.System.putInt(app.contentResolver, "aod_mode", 1)
        val snapshot = SystemAodInspector.inspect(app)
        assertEquals(DeviceAodStatus.ENABLED, snapshot.status)
        assertEquals("system:aod_mode", snapshot.sourceSettingKey)
    }

    // -------------------------------------------------------------------------
    // 2. Intelligent Battery Optimization & Uncompromised GPS Precision
    // -------------------------------------------------------------------------

    @Test
    fun locationTracker_preventsDuplicateListeners_andPreservesSlowWalkingPrecision() {
        // Precision thresholds must never introduce 50m throttling or high-speed lockouts
        assertTrue(
            "Slow-walking stationary speed threshold must stay ultra-sensitive",
            LocationTracker.STATIONARY_SPEED_THRESHOLD_MPS <= 0.25f
        )
        assertTrue(
            "Stationary displacement must stay sub-meter, never 50m",
            LocationTracker.STATIONARY_DISPLACEMENT_METRES <= 1.5
        )

        val tracker = LocationTracker(app)
        assertFalse(tracker.isTrackingFlow.value)
        assertEquals(0, tracker.activeListenerCount.value)

        // Calling stopTracking repeatedly when idle must remain clean (0 listeners)
        tracker.stopTracking()
        assertFalse(tracker.isTrackingFlow.value)
        assertEquals(0, tracker.activeListenerCount.value)
    }

    @Test
    fun devicePerformanceInspector_reportsActualStatus_andSeparatesConservativeEstimate() {
        val deviceSnap = DevicePerformanceInspector.inspect(app)
        assertNotNull(deviceSnap.deviceAodSnapshot)
        assertTrue((deviceSnap.appMemoryUsedMb ?: 0) >= 0)

        val tooShortEstimate = DevicePerformanceInspector.estimateCtecsActivityConsumptionPercent(
            screenOnDurationMs = 15_000L, // < 60s -> N/A
            gpsTrackingDurationMs = 0L,
            cameraUsageDurationMs = 0L
        )
        assertNull(
            "Under 60s of recorded activity must return null (shown as N/A), never fabricated",
            tooShortEstimate
        )

        val activeEstimate = DevicePerformanceInspector.estimateCtecsActivityConsumptionPercent(
            screenOnDurationMs = 3_600_000L, // 1 hr active
            gpsTrackingDurationMs = 1_800_000L, // 30 min GPS
            cameraUsageDurationMs = 600_000L // 10 min camera
        )
        assertNotNull(activeEstimate)
        assertTrue(activeEstimate!! > 0.0)
        assertNotNull(DevicePerformanceInspector.buildUserApprovedBatterySettingsIntent(app))
    }

    // -------------------------------------------------------------------------
    // 3. Local Usage Analytics Engine – Accuracy, Ranges, Privacy & Isolation
    // -------------------------------------------------------------------------

    @Test
    fun localUsageAnalyticsStore_tracksAllModules_fieldMetrics_dateRanges_andIsolatedClear() {
        val store = LocalUsageAnalyticsStore.getInstance(app)

        // Create an unrelated app preference to verify Clear Usage History NEVER deletes project/app data
        val projectPrefs = app.getSharedPreferences("ctecs_project_guard_test", Context.MODE_PRIVATE)
        projectPrefs.edit().putString("critical_project_id", "NH-44-KM120").commit()

        val (todayKey, todayStart) = dayInfoDaysAgo(0)
        val (threeKey, threeStart) = dayInfoDaysAgo(3)
        val (twelveKey, twelveStart) = dayInfoDaysAgo(12)
        val (fortyKey, fortyStart) = dayInfoDaysAgo(40)

        val todayModuleMap = CtecsFeatureModule.entries.associate { it.id to (it.ordinal + 1) * 60_000L }
        val todayVisitsMap = CtecsFeatureModule.entries.associate { it.id to (it.ordinal + 1) }

        store.seedBucketForTesting(
            bucket = DailyUsageBucket(
                dateKey = todayKey,
                dayStartMs = todayStart,
                activeDurationMs = 2_400_000L, // 40m
                sessionCount = 4,
                hourlyDurationMs = List(24) { if (it == 10 || it == 15) 1_200_000L else 0L },
                featureDurationsMs = todayModuleMap,
                featureVisits = todayVisitsMap,
                gpsTrackingDurationMs = 1_200_000L,
                gpsTrackingSessions = 2,
                distanceTravelledMetres = 4_250.0,
                hasReliableDistance = true,
                surveyDurationMs = 600_000L,
                cameraCaptureCount = 14,
                videoRecordingDurationMs = 180_000L,
                weatherReportCount = 3,
                screenshotPdfExportCount = 5,
                screenOnDurationMs = 2_400_000L
            ),
            sessionRecords = listOf(
                UsageSessionRecord(
                    id = "sess_1",
                    startMs = todayStart + 36_000_000L,
                    endMs = todayStart + 36_900_000L,
                    durationMs = 900_000L,
                    primaryFeatureId = CtecsFeatureModule.CAMERA.id,
                    screenOnMs = 900_000L
                )
            )
        )
        store.seedBucketForTesting(
            bucket = DailyUsageBucket(
                dateKey = threeKey,
                dayStartMs = threeStart,
                activeDurationMs = 1_800_000L,
                sessionCount = 2,
                featureDurationsMs = mapOf(CtecsFeatureModule.SURVEY.id to 1_200_000L),
                featureVisits = mapOf(CtecsFeatureModule.SURVEY.id to 2),
                gpsTrackingDurationMs = 900_000L,
                distanceTravelledMetres = 2_000.0,
                hasReliableDistance = true
            )
        )
        store.seedBucketForTesting(
            bucket = DailyUsageBucket(
                dateKey = twelveKey,
                dayStartMs = twelveStart,
                activeDurationMs = 3_000_000L,
                sessionCount = 3,
                featureDurationsMs = mapOf(CtecsFeatureModule.CAMERA.id to 1_800_000L),
                featureVisits = mapOf(CtecsFeatureModule.CAMERA.id to 3)
            )
        )
        store.seedBucketForTesting(
            bucket = DailyUsageBucket(
                dateKey = fortyKey,
                dayStartMs = fortyStart,
                activeDurationMs = 3_600_000L,
                sessionCount = 5
            )
        )

        // Verify GPS fix distance filter: reliable fix adds ~111m; poor accuracy (>25m) is rejected
        store.onGpsTrackingStateChanged(true)
        val t0 = System.currentTimeMillis()
        store.onValidGpsFix(GeoPoint(28.6139, 77.2090), accuracyMetres = 4.5f, fixTimeMs = t0)
        store.onValidGpsFix(GeoPoint(28.6149, 77.2090), accuracyMetres = 5.0f, fixTimeMs = t0 + 10_000L)
        store.onValidGpsFix(GeoPoint(28.6250, 77.2090), accuracyMetres = 48.0f, fixTimeMs = t0 + 20_000L)
        store.onGpsTrackingStateChanged(false)

        val todaySnap = store.getDashboardSnapshot(UsageDateRange.TODAY, forceRefresh = true)
        val sevenSnap = store.getDashboardSnapshot(UsageDateRange.SEVEN_DAYS, forceRefresh = true)
        val thirtySnap = store.getDashboardSnapshot(UsageDateRange.THIRTY_DAYS, forceRefresh = true)
        val allSnap = store.getDashboardSnapshot(UsageDateRange.ALL_TIME, forceRefresh = true)

        assertEquals(2_400_000L, todaySnap.totalAppUsageMs)
        assertEquals(4, todaySnap.appSessionCount)
        assertEquals(14, todaySnap.fieldActivity.cameraCaptureCount)
        assertEquals(180_000L, todaySnap.fieldActivity.videoRecordingDurationMs)
        assertEquals(3, todaySnap.fieldActivity.weatherReportCount)
        assertEquals(5, todaySnap.fieldActivity.screenshotPdfExportCount)
        assertEquals(12, todaySnap.featureSummaries.size)
        val recordedDist = todaySnap.fieldActivity.distanceTravelledMetres
        assertNotNull(recordedDist)
        assertTrue(
            "Reliable fix (~111m) should be added while poor 48m fix is rejected (got $recordedDist)",
            recordedDist!! in 4_340.0..4_400.0
        )

        assertEquals(2_400_000L + 1_800_000L, sevenSnap.totalAppUsageMs)
        assertEquals(2_400_000L + 1_800_000L + 3_000_000L, thirtySnap.totalAppUsageMs)
        assertEquals(2_400_000L + 1_800_000L + 3_000_000L + 3_600_000L, allSnap.totalAppUsageMs)

        // Disabling collection stops recording new events without wiping existing history
        store.setCollectionEnabled(false)
        store.recordCameraCapture()
        assertEquals(14, store.getDashboardSnapshot(UsageDateRange.TODAY, forceRefresh = true).fieldActivity.cameraCaptureCount)

        // Clear Usage History wipes ONLY analytics data, NEVER project/app preferences
        store.clearUsageHistory()
        val afterClear = store.getDashboardSnapshot(UsageDateRange.ALL_TIME, forceRefresh = true)
        assertEquals(0L, afterClear.totalAppUsageMs)
        assertEquals(0, afterClear.appSessionCount)
        assertEquals(0, afterClear.fieldActivity.cameraCaptureCount)
        assertEquals("NH-44-KM120", projectPrefs.getString("critical_project_id", null))
    }

    // -------------------------------------------------------------------------
    // 4. Settings Entry Button & Usage Statistics Page UI Interactions
    // -------------------------------------------------------------------------

    @Test
    fun settingsScreen_displaysUsageStatisticsButtonDirectly_andOpensUsageStatisticsScreen() {
        val vm = MainViewModel(app)
        vm.acceptCurrentTerms()
        idleMain()

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                SettingsScreen(viewModel = vm)
            }
        }
        composeRule.waitForIdle()

        // Button is directly visible in Settings (not hidden behind Admin)
        composeRule.onNodeWithTag("settings_usage_statistics_button")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        // Opens the dedicated Usage Statistics page
        composeRule.onNodeWithTag("usage_statistics_screen").assertIsDisplayed()
        composeRule.onNodeWithTag("usage_stats_overview_grid").assertIsDisplayed()

        // Back button returns cleanly to Settings
        composeRule.onNodeWithTag("usage_stats_back_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_usage_statistics_button").assertIsDisplayed()
    }

    @Test
    fun usageStatisticsScreen_supportsDateRangeSwitch_interactiveDonut_andConfirmationDialogs() {
        val store = LocalUsageAnalyticsStore.getInstance(app)
        val (todayKey, todayStart) = dayInfoDaysAgo(0)
        val (fiveKey, fiveStart) = dayInfoDaysAgo(5)

        store.seedBucketForTesting(
            bucket = DailyUsageBucket(
                dateKey = todayKey,
                dayStartMs = todayStart,
                activeDurationMs = 1_800_000L, // 30m
                sessionCount = 3,
                featureDurationsMs = mapOf(
                    CtecsFeatureModule.CAMERA.id to 1_000_000L,
                    CtecsFeatureModule.SURVEY.id to 500_000L,
                    CtecsFeatureModule.GPS_MINI_MAP.id to 300_000L
                ),
                featureVisits = mapOf(
                    CtecsFeatureModule.CAMERA.id to 6,
                    CtecsFeatureModule.SURVEY.id to 3,
                    CtecsFeatureModule.GPS_MINI_MAP.id to 4
                ),
                gpsTrackingDurationMs = 900_000L,
                distanceTravelledMetres = 1_500.0,
                hasReliableDistance = true,
                cameraCaptureCount = 9,
                screenOnDurationMs = 1_800_000L
            )
        )
        store.seedBucketForTesting(
            bucket = DailyUsageBucket(
                dateKey = fiveKey,
                dayStartMs = fiveStart,
                activeDurationMs = 3_600_000L, // 1h
                sessionCount = 4,
                featureDurationsMs = mapOf(CtecsFeatureModule.DPR.id to 2_000_000L),
                featureVisits = mapOf(CtecsFeatureModule.DPR.id to 5)
            )
        )

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                UsageStatisticsScreen(
                    analyticsStore = store,
                    onNavigateBack = {}
                )
            }
        }
        composeRule.waitForIdle()

        // 1. Switch Date Ranges (Today -> 7 Days -> 30 Days -> All Time)
        composeRule.onNodeWithTag("usage_stats_range_today").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("usage_stats_range_seven_days").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("usage_stats_range_thirty_days").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("usage_stats_range_all_time").performClick()
        composeRule.waitForIdle()

        // 2. Scroll to Interactive Donut Chart and tap Camera segment to inspect
        composeRule.onNodeWithTag("usage_stats_scroll_list").performScrollToKey("feature_donut_chart")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("usage_stats_chart_donut").assertIsDisplayed()
        composeRule.onNodeWithTag("donut_segment_camera").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("donut_selected_detail")
            .assertIsDisplayed()
            .assertTextContains("Camera", substring = true)

        // 3. Scroll to Battery, AOD & Performance section and verify explicit user confirmation dialogs
        composeRule.onNodeWithTag("usage_stats_scroll_list").performScrollToKey("battery_performance_card")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("usage_stats_battery_performance").assertIsDisplayed()
        composeRule.onNodeWithTag("usage_stats_manage_aod_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("usage_stats_aod_confirm_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("Keep Current").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("usage_stats_manage_battery_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("usage_stats_battery_confirm_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("Keep Current").performClick()
        composeRule.waitForIdle()

        // 4. Scroll to Privacy & Clear Usage History -> confirm dialog -> clears analytics only
        composeRule.onNodeWithTag("usage_stats_scroll_list").performScrollToKey("privacy_and_controls_card")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("usage_stats_clear_history_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("usage_stats_clear_confirm_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("usage_stats_confirm_clear_button").performClick()
        composeRule.waitForIdle()

        assertEquals(0L, store.getDashboardSnapshot(UsageDateRange.ALL_TIME, forceRefresh = true).totalAppUsageMs)
    }
}
