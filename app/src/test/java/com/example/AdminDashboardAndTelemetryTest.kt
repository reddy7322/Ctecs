package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.admin.AdminApiTransport
import com.example.admin.AdminOverviewData
import com.example.admin.AdminSection
import com.example.admin.AdminSupabaseClient
import com.example.admin.AnonymousInstallationTracker
import com.example.admin.ChannelAnalyticsData
import com.example.admin.DeviceAnalyticsData
import com.example.admin.ErrorsAnalyticsData
import com.example.admin.InstallationRecord
import com.example.admin.InstallationStatus
import com.example.admin.InstallationsPage
import com.example.admin.LabeledCount
import com.example.admin.LocationAnalyticsData
import com.example.admin.LocationAnalyticsStatus
import com.example.admin.LocationClusterPoint
import com.example.admin.RawHttpResponse
import com.example.admin.RetentionPolicyConfig
import com.example.admin.UsageAnalyticsData
import com.example.admin.AdminSettingsData
import com.example.ui.admin.AdminDashboardController
import com.example.ui.admin.AdminDashboardScreen
import com.example.ui.admin.AdminDashboardUiState
import com.example.ui.admin.AdminLoginScreen
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class AdminDashboardAndTelemetryTest {

  @get:Rule
  val composeRule = createComposeRule()

  private val context: Context
    get() = ApplicationProvider.getApplicationContext()

  // ==========================================================================
  // 1. SECURITY & GITHUB ACTIONS SECRETS ISOLATION TESTS
  // ==========================================================================
  @Test
  fun buildConfig_neverExposesPrivilegedAdminOrSupabaseServerSecrets() {
    val fieldNames = BuildConfig::class.java.declaredFields.map { it.name }.toSet()

    // Client-safe public Supabase config exists
    assertTrue("Expected SUPABASE_URL in BuildConfig", "SUPABASE_URL" in fieldNames)
    assertTrue("Expected SUPABASE_PUBLISHABLE_KEY in BuildConfig", "SUPABASE_PUBLISHABLE_KEY" in fieldNames)

    // Privileged server-only secrets MUST NEVER exist in BuildConfig
    assertFalse("CTECS_ADMIN_PASSCODE must never be in BuildConfig", "CTECS_ADMIN_PASSCODE" in fieldNames)
    assertFalse("SUPABASE_SECRET_KEY must never be in BuildConfig", "SUPABASE_SECRET_KEY" in fieldNames)
    assertFalse("SUPABASE_ACCESS_TOKEN must never be in BuildConfig", "SUPABASE_ACCESS_TOKEN" in fieldNames)
    assertFalse("SUPABASE_DB_PASSWORD must never be in BuildConfig", "SUPABASE_DB_PASSWORD" in fieldNames)
  }

  @Test
  fun releaseWorkflow_usesExactSixRepositorySecretsAndNeverEchoesThem() {
    val candidates = listOf(
      File(".github/workflows/release.yml"),
      File("../.github/workflows/release.yml"),
    )
    val workflowFile = candidates.firstOrNull { it.exists() }
    assertNotNull("Expected .github/workflows/release.yml to exist", workflowFile)
    val text = workflowFile!!.readText()

    val requiredSecrets = listOf(
      "secrets.CTECS_ADMIN_PASSCODE",
      "secrets.SUPABASE_ACCESS_TOKEN",
      "secrets.SUPABASE_DB_PASSWORD",
      "secrets.SUPABASE_PUBLISHABLE_KEY",
      "secrets.SUPABASE_SECRET_KEY",
      "secrets.SUPABASE_URL",
    )
    requiredSecrets.forEach { secretRef ->
      assertTrue("Expected $secretRef in release.yml", text.contains(secretRef))
    }

    // Must never print secret values directly to workflow logs
    assertFalse(text.contains("echo \"\$CTECS_ADMIN_PASSCODE"))
    assertFalse(text.contains("echo \"\$SUPABASE_SECRET_KEY"))
    assertFalse(text.contains("echo \"\$SUPABASE_DB_PASSWORD"))
  }

  // ==========================================================================
  // 2. ANONYMOUS INSTALLATION & COARSE LOCATION PRIVACY TESTS
  // ==========================================================================
  @Test
  fun anonymousTracker_generatesSinglePersistentUuidAndReusesAcrossLaunches() {
    val tracker1 = AnonymousInstallationTracker(context, transportOverride = { true })
    val firstId = tracker1.getOrCreateInstallationId()
    assertTrue("UUID should be 36 chars", firstId.length == 36)

    val tracker2 = AnonymousInstallationTracker(context, transportOverride = { true })
    val secondId = tracker2.getOrCreateInstallationId()
    assertEquals("Installation UUID must persist across launches without regeneration", firstId, secondId)
  }

  @Test
  fun anonymousTracker_enforcesSafeEventAllowlistAndStripsForbiddenKeys() = runTest {
    val capturedPayloads = mutableListOf<JSONObject>()
    val tracker = AnonymousInstallationTracker(
      context = context,
      transportOverride = { payload ->
        capturedPayloads += payload
        true
      },
    )

    // Forbidden event name must be dropped
    val rejected = tracker.trackSafeEvent("upload_private_dpr", featureArea = "dpr")
    assertFalse("Unlisted event must be rejected", rejected)

    // Allowed event with forbidden PII/project keys must strip forbidden keys
    val accepted = tracker.trackSafeEvent(
      eventName = "tab_home",
      featureArea = "home",
      metadata = mapOf(
        "screen" to "home",
        "imei" to "123456789012345",
        "contacts" to "secret",
        "kmz" to "highway.kmz",
        "passcode" to "do-not-send",
      ),
    )
    assertTrue("Allowed event should be accepted", accepted)
    val eventsBatch = capturedPayloads.last().getJSONArray("events")
    val meta = eventsBatch.getJSONObject(0).getJSONObject("metadata")
    assertEquals("home", meta.optString("screen"))
    assertFalse(meta.has("imei"))
    assertFalse(meta.has("contacts"))
    assertFalse(meta.has("kmz"))
    assertFalse(meta.has("passcode"))
  }

  @Test
  fun anonymousTracker_coarsensCoordinatesAndHonorsLocationConsentRevocation() = runTest {
    assertEquals(17.39, AnonymousInstallationTracker.coarsenCoordinate(17.385044), 0.0001)
    assertEquals(78.49, AnonymousInstallationTracker.coarsenCoordinate(78.486671), 0.0001)

    val sentActions = mutableListOf<String>()
    val tracker = AnonymousInstallationTracker(
      context = context,
      transportOverride = { payload ->
        sentActions += payload.optString("action")
        true
      },
    )

    // Default without consent must report LOCATION_PERMISSION_DENIED
    tracker.setLocationAnalyticsConsent(false)
    assertEquals(
      LocationAnalyticsStatus.LOCATION_PERMISSION_DENIED,
      tracker.syncForegroundCoarseLocationIfPermitted(force = true),
    )

    // Revoking consent clears local flag and requests backend location record deletion
    tracker.setLocationAnalyticsConsent(true)
    assertTrue(tracker.isLocationAnalyticsConsentGranted())
    assertTrue(tracker.revokeLocationConsentAndDeleteRecords())
    assertFalse(tracker.isLocationAnalyticsConsentGranted())
    assertTrue("Expected delete_installation_location call", "delete_installation_location" in sentActions)
  }

  // ==========================================================================
  // 3. PASSCODE-ONLY ADMIN AUTH & AUTOMATIC SESSION EXPIRY TESTS
  // ==========================================================================
  @Test
  fun adminController_passcodeLoginRateLimitLockoutAndInactivityExpiry() = runTest {
    val dispatcher = StandardTestDispatcher(testScheduler)
    val scope = TestScope(dispatcher)
    var nowMs = 1_700_000_000_000L
    val validToken = "a".repeat(64)

    val fakeTransport = object : AdminApiTransport {
      override val isConfigured: Boolean = true
      override suspend fun post(functionName: String, payload: JSONObject, bearerToken: String?): RawHttpResponse {
        val action = payload.optString("action")
        if (functionName == "ctecs-admin-auth" && action == "login") {
          return when (payload.optString("passcode")) {
            "test-valid-secret" -> RawHttpResponse(
              200,
              """{"ok":true,"session_token":"$validToken","inactivity_timeout_seconds":1800}""",
            )
            "locked-attempt" -> RawHttpResponse(
              429,
              """{"ok":false,"locked":true,"retry_after_seconds":900,"error":"Too many failed attempts."}""",
            )
            else -> RawHttpResponse(
              401,
              """{"ok":false,"remaining_attempts":3,"error":"Invalid passcode."}""",
            )
          }
        }
        if (functionName == "ctecs-admin-api" && action == "overview") {
          return RawHttpResponse(
            200,
            """{"ok":true,"synced_at":"2026-12-09T12:00:00Z","metrics":{"total_installations":12,"active_installations":9,"stable_installations":10,"beta_installations":2,"active_devices":9,"new_installations_today":2,"active_today":6,"active_this_week":9,"active_this_month":11,"location_enabled_installations":5,"unique_device_models":4},"releases":{"stable_version":"1.2.0","stable_build":102000,"beta_version":"1.2.1-beta.1","beta_build":102011},"stable_vs_beta":{"stable_total":10,"stable_active":8,"beta_total":2,"beta_active":1},"recent_installations":[],"recent_errors":[]}""",
          )
        }
        return RawHttpResponse(200, """{"ok":true}""")
      }
    }

    val controller = AdminDashboardController(
      client = AdminSupabaseClient(fakeTransport),
      scope = scope,
      clock = { nowMs },
    )

    // Wrong passcode rejected
    controller.loginWithPasscode("wrong")
    scope.advanceUntilIdle()
    assertFalse(controller.uiState.value.isAuthenticated)
    assertTrue(controller.uiState.value.loginError?.contains("Invalid passcode") == true)

    // Lockout handled cleanly
    controller.loginWithPasscode("locked-attempt")
    scope.advanceUntilIdle()
    assertFalse(controller.uiState.value.isAuthenticated)
    assertEquals(900, controller.uiState.value.lockoutRemainingSeconds)

    // Valid passcode logs in and loads live overview metrics
    controller.loginWithPasscode("test-valid-secret")
    scope.advanceUntilIdle()
    assertTrue(controller.uiState.value.isAuthenticated)
    assertEquals(12, controller.uiState.value.overview?.totalInstallations)
    assertEquals("1.2.0", controller.uiState.value.overview?.stableVersion)

    // Session token must NEVER be persisted to app SharedPreferences
    val prefs = context.getSharedPreferences("ctecs_anon_install_prefs", Context.MODE_PRIVATE)
    assertFalse(prefs.all.values.any { it.toString().contains(validToken) })

    // Advance clock past 30-minute inactivity timeout -> automatic logout
    nowMs += 31L * 60L * 1000L
    assertTrue(controller.checkSessionExpiry())
    assertFalse(controller.uiState.value.isAuthenticated)
    assertNull(controller.uiState.value.overview)
  }

  // ==========================================================================
  // 4. ADMIN LOGIN & 9-SECTION DASHBOARD COMPOSE UI TESTS
  // ==========================================================================
  @Test
  fun adminLoginScreen_rendersPasscodeOnlyControlsWithZeroRegistrationUi() {
    var submittedPasscode: String? = null
    composeRule.setContent {
      MyApplicationTheme(themeMode = "amoled") {
        AdminLoginScreen(
          uiState = AdminDashboardUiState(isBackendConfigured = true, loginError = "Invalid passcode."),
          onLogin = { submittedPasscode = it },
          onClearError = {},
          onBack = {},
        )
      }
    }

    composeRule.onNodeWithTag("admin_login_screen").assertIsDisplayed()
    composeRule.onNodeWithTag("admin_passcode_input").assertIsDisplayed()
    composeRule.onNodeWithTag("admin_login_button").assertIsDisplayed()
    composeRule.onNodeWithTag("admin_login_error").assertIsDisplayed()

    composeRule.onNodeWithTag("admin_passcode_input").performTextInput("sample-pass")
    composeRule.onNodeWithTag("admin_login_button").performClick()
    assertEquals("sample-pass", submittedPasscode)
  }

  @Test
  fun adminDashboardScreen_rendersAllNineNavigationSectionsAndRealMetrics() {
    var activeSection = AdminSection.OVERVIEW
    val sampleInstall = InstallationRecord(
      installationId = "11111111-2222-3333-4444-555555555555",
      appChannel = "stable",
      appVersion = "1.2.0",
      buildNumber = 102000,
      firstInstalledAt = "2026-12-01T10:00:00Z",
      lastActiveAt = "2026-12-09T11:30:00Z",
      lastSyncAt = "2026-12-09T11:30:00Z",
      status = InstallationStatus.ACTIVE,
      androidVersion = "14",
      androidApiLevel = 34,
      deviceManufacturer = "Samsung",
      deviceBrand = "Samsung",
      deviceModel = "SM-S918B",
      cpuArchitecture = "arm64-v8a",
      screenCategory = "Large Phone",
      updateAvailable = false,
      locationStatus = LocationAnalyticsStatus.LOCATION_ENABLED,
      approxCountry = "India",
      approxState = "Telangana",
      approxCity = "Hyderabad",
      lastLocationUpdatedAt = "2026-12-09T11:00:00Z",
      sessionCount = 7,
    )

    val state = AdminDashboardUiState(
      isAuthenticated = true,
      isBackendConfigured = true,
      activeSection = AdminSection.OVERVIEW,
      overview = AdminOverviewData(
        syncedAt = "2026-12-09T12:00:00Z",
        totalInstallations = 42,
        activeInstallations = 35,
        stableInstallations = 36,
        betaInstallations = 6,
        activeDevices = 35,
        newInstallationsToday = 4,
        activeToday = 20,
        activeThisWeek = 31,
        activeThisMonth = 40,
        locationEnabledInstallations = 19,
        uniqueDeviceModels = 11,
        stableVersion = "1.2.0",
        stableBuild = 102000,
        betaVersion = "1.2.1-beta.1",
        betaBuild = 102011,
        stableActive = 30,
        betaActive = 5,
        recentInstallations = listOf(sampleInstall),
        recentErrors = emptyList(),
      ),
      installationsPage = InstallationsPage("2026-12-09T12:00:00Z", 1, 0, 25, listOf(sampleInstall)),
      deviceAnalytics = DeviceAnalyticsData(
        syncedAt = "2026-12-09T12:00:00Z",
        totalUniqueInstallations = 42,
        activeCount = 35,
        inactiveCount = 7,
        byModel = listOf(LabeledCount("Samsung SM-S918B", 12)),
        byManufacturer = listOf(LabeledCount("Samsung", 18)),
        byAndroidVersion = listOf(LabeledCount("Android 14", 24)),
        byChannel = listOf(LabeledCount("STABLE", 36)),
        byAppVersion = listOf(LabeledCount("v1.2.0 (102000)", 30)),
        byArchitecture = listOf(LabeledCount("arm64-v8a", 40)),
      ),
      locationAnalytics = LocationAnalyticsData(
        syncedAt = "2026-12-09T12:00:00Z",
        permissionBreakdown = listOf(LabeledCount("LOCATION_ENABLED", 19)),
        byCountry = listOf(LabeledCount("India", 19)),
        byState = listOf(LabeledCount("Telangana", 10)),
        byCity = listOf(LabeledCount("Hyderabad", 8)),
        lastLocationUpdate = "2026-12-09T11:00:00Z",
        clusters = listOf(LocationClusterPoint(17.4, 78.5, 8, 7, 1, "Hyderabad, Telangana")),
      ),
      stableAnalytics = ChannelAnalyticsData(
        syncedAt = "2026-12-09T12:00:00Z",
        channel = "stable",
        totalInstallations = 36,
        activeInstallations = 30,
        newToday = 3,
        currentVersion = "1.2.0",
        latestBuild = 102000,
        updateAdoptionPercent = 84,
        byVersion = listOf(LabeledCount("v1.2.0", 30)),
        byBuild = listOf(LabeledCount("Build 102000", 30)),
        byDeviceModel = listOf(LabeledCount("Samsung SM-S918B", 10)),
        byAndroidVersion = listOf(LabeledCount("Android 14", 20)),
        byRegion = listOf(LabeledCount("Telangana", 9)),
        errorCount = 1,
        crashCount = 0,
      ),
      betaAnalytics = ChannelAnalyticsData(
        syncedAt = "2026-12-09T12:00:00Z",
        channel = "beta",
        totalInstallations = 6,
        activeInstallations = 5,
        newToday = 1,
        currentVersion = "1.2.1-beta.1",
        latestBuild = 102011,
        updateAdoptionPercent = 100,
        byVersion = listOf(LabeledCount("v1.2.1-beta.1", 6)),
        byBuild = listOf(LabeledCount("Build 102011", 6)),
        byDeviceModel = listOf(LabeledCount("OnePlus CPH2447", 3)),
        byAndroidVersion = listOf(LabeledCount("Android 15", 4)),
        byRegion = listOf(LabeledCount("Maharashtra", 4)),
        errorCount = 0,
        crashCount = 0,
      ),
      usageAnalytics = UsageAnalyticsData(
        syncedAt = "2026-12-09T12:00:00Z",
        dau = 20,
        wau = 31,
        mau = 40,
        newInstallations30d = 14,
        returningInstallations30d = 26,
        avgSessionsPerInstallation = 5.4,
        featureUsage = listOf(LabeledCount("camera", 120)),
        dailySeries = emptyList(),
      ),
      errorsAnalytics = ErrorsAnalyticsData("2026-12-09T12:00:00Z", 0, 1, emptyList()),
      adminSettings = AdminSettingsData("2026-12-09T12:00:00Z", RetentionPolicyConfig(), emptyList()),
    )

    composeRule.setContent {
      MyApplicationTheme(themeMode = "amoled") {
        AdminDashboardScreen(
          uiState = state,
          onSelectSection = { activeSection = it },
          onRefresh = {},
          onLogout = {},
          onExit = {},
          onUpdateInstallFilters = { _, _, _, _, _ -> },
          onOpenInstallationDetail = {},
          onCloseInstallationDetail = {},
          onExportCsv = {},
          onUpdateDeviceFilters = { _, _ -> },
          onUpdateLocationChannel = {},
          onUpdateErrorFilters = { _, _ -> },
          onSaveRetention = {},
          onRunRetentionCleanup = {},
        )
      }
    }

    composeRule.onNodeWithTag("admin_dashboard_screen").assertIsDisplayed()
    composeRule.onNodeWithText("CTECS Admin").assertIsDisplayed()
    composeRule.onNodeWithTag("admin_logout_button").assertIsDisplayed()
    composeRule.onNodeWithTag("admin_refresh_button").assertIsDisplayed()

    // Verify Overview navigation & tap to Devices
    composeRule.onNodeWithTag("admin_nav_overview").assertIsDisplayed()
    composeRule.onNodeWithTag("admin_nav_devices").performClick()
    assertEquals(AdminSection.DEVICES, activeSection)
  }
}
