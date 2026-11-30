package com.example

import android.Manifest
import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.admin.AdminChannelFilter
import com.example.admin.AdminDashboardSnapshot
import com.example.admin.AdminDashboardUiState
import com.example.admin.AdminDateFilter
import com.example.admin.AdminDeviceLocation
import com.example.admin.AdminHttpResult
import com.example.admin.AdminInstallationRecord
import com.example.admin.AdminOverviewStats
import com.example.admin.AdminResult
import com.example.admin.AdminSession
import com.example.admin.AdminTransport
import com.example.admin.ChannelTrackingSummary
import com.example.admin.ForegroundLocationSample
import com.example.admin.InstallationTelemetryManager
import com.example.admin.LocationTrackingPrivacyState
import com.example.admin.SupabaseAdminClient
import com.example.admin.TelemetryHttpResult
import com.example.admin.TelemetryTransport
import com.example.admin.VersionBreakdownItem
import com.example.ui.admin.AdminDashboardScreen
import com.example.ui.admin.AdminPasscodeDialog
import com.example.ui.admin.LocationTrackingPrivacyDialog
import com.example.ui.theme.MyApplicationTheme
import com.example.update.AppReleaseChannel
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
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
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SupabaseAdminDashboardTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var appContext: Application

    @Before
    fun setUp() {
        appContext = ApplicationProvider.getApplicationContext()
        appContext.getSharedPreferences("ctecs_installation_telemetry", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun installationTelemetry_generatesStableRandomUuid_upgradesChannelAndDeduplicatesOfflineQueue() =
        runBlocking {
            val capturedPayloads = mutableListOf<JSONObject>()
            var shouldFailNetwork = true
            var currentTimeMs = 1_730_000_000_000L
            var currentVersion = "1.0.0"
            var currentChannel = AppReleaseChannel.STABLE

            val fakeTransport = object : TelemetryTransport {
                override suspend fun post(
                    url: String,
                    publishableKey: String,
                    jsonBody: String
                ): TelemetryHttpResult {
                    if (shouldFailNetwork) {
                        throw java.io.IOException("Offline")
                    }
                    capturedPayloads.add(JSONObject(jsonBody))
                    return TelemetryHttpResult(
                        statusCode = 200,
                        body = """{"ok":true,"synced_at":"2026-11-29T12:00:00.000Z","update_status":"new_install"}"""
                    )
                }
            }

            val manager = InstallationTelemetryManager(
                context = appContext,
                transport = fakeTransport,
                endpointUrlProvider = { "https://ytrolykqyjqwjwtifxmi.supabase.co/functions/v1/ctecs-telemetry" },
                publishableKeyProvider = { "sb_publishable_test_key" },
                appVersionProvider = { currentVersion },
                appVersionCodeProvider = { 10 },
                channelProvider = { currentChannel },
                clockProvider = { currentTimeMs },
                deviceEnvironmentProvider = { com.example.admin.DeviceEnvironmentInfo.physicalDevice() }
            )

            val installId1 = manager.getOrCreateInstallationId()
            val installId2 = manager.getOrCreateInstallationId()
            assertEquals("Installation ID must remain stable", installId1, installId2)
            assertNotNull("Installation ID must be valid UUID", UUID.fromString(installId1))

            assertFalse(manager.syncInstallation())
            assertEquals(1, manager.getPendingQueueSize())
            assertFalse(manager.syncInstallation(force = true))
            assertEquals("Routine offline heartbeats must deduplicate", 1, manager.getPendingQueueSize())

            shouldFailNetwork = false
            assertTrue(manager.syncInstallation())
            assertEquals(0, manager.getPendingQueueSize())
            assertEquals(1, capturedPayloads.size)
            assertEquals(installId1, capturedPayloads[0].getString("installation_id"))
            assertEquals("1.0.0", capturedPayloads[0].getString("app_version"))
            assertEquals("stable", capturedPayloads[0].getString("release_channel"))
            assertFalse("Location must NOT be sent without opt-in", capturedPayloads[0].has("location"))

            currentTimeMs += 60_000L
            assertTrue(manager.syncInstallation())
            assertEquals("Throttled heartbeat should not send extra request", 1, capturedPayloads.size)

            currentVersion = "1.1.0-beta.1"
            currentChannel = AppReleaseChannel.BETA
            assertTrue(manager.syncInstallation())
            assertEquals(2, capturedPayloads.size)
            assertEquals("1.1.0-beta.1", capturedPayloads[1].getString("app_version"))
            assertEquals("beta", capturedPayloads[1].getString("release_channel"))
        }

    @Test
    fun installationTelemetry_respectsLocationConsentPermissionAndSupportsDeletion() =
        runBlocking {
            val captured = mutableListOf<JSONObject>()
            val transport = object : TelemetryTransport {
                override suspend fun post(
                    url: String,
                    publishableKey: String,
                    jsonBody: String
                ): TelemetryHttpResult {
                    captured.add(JSONObject(jsonBody))
                    return TelemetryHttpResult(200, """{"ok":true,"synced_at":"2026-11-29T12:10:00.000Z"}""")
                }
            }

            val manager = InstallationTelemetryManager(
                context = appContext,
                transport = transport,
                endpointUrlProvider = { "https://ytrolykqyjqwjwtifxmi.supabase.co/functions/v1/ctecs-telemetry" },
                publishableKeyProvider = { "sb_publishable_test_key" },
                deviceEnvironmentProvider = { com.example.admin.DeviceEnvironmentInfo.physicalDevice() }
            )

            val sample = ForegroundLocationSample(
                latitude = 19.0760,
                longitude = 72.8777,
                accuracyMeters = 8.5f,
                approximateLocation = "Mumbai, MH"
            )

            assertTrue(manager.syncInstallation(force = true, optionalForegroundLocation = sample))
            assertEquals(1, captured.size)
            assertFalse("Must not send location when opted out", captured[0].has("location"))

            manager.setLocationOptIn(true, retentionDays = 14)
            assertTrue(manager.syncInstallation(force = true, optionalForegroundLocation = sample))
            assertEquals(2, captured.size)
            assertFalse("Must not send location without OS permission", captured[1].has("location"))

            Shadows.shadowOf(appContext).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
            manager.refreshPermissionState()
            assertTrue(manager.syncInstallation(force = true, optionalForegroundLocation = sample))
            assertEquals(3, captured.size)
            val loc = captured[2].optJSONObject("location")
            assertNotNull("Location should attach when opted in and permitted", loc)
            assertTrue(loc!!.getBoolean("consent_granted"))
            assertEquals(19.0760, loc.getDouble("latitude"), 0.0001)
            assertEquals(72.8777, loc.getDouble("longitude"), 0.0001)
            assertEquals(14, loc.getInt("retention_days"))

            assertTrue(manager.deleteStoredLocation())
            assertEquals("delete_location", captured.last().getString("action"))
            assertFalse(manager.locationPrivacyState.value.hasStoredServerLocation)
        }

    @Test
    fun adminClient_authenticatesViaServer_parsesDashboard_changesPasscode_andExpiresSession() =
        runBlocking {
            val nowMs = 1_760_000_000_000L
            val seenActions = mutableListOf<String>()

            val fakeTransport = object : AdminTransport {
                override suspend fun post(
                    url: String,
                    publishableKey: String,
                    sessionToken: String?,
                    jsonBody: String
                ): AdminHttpResult {
                    val req = JSONObject(jsonBody)
                    val action = req.getString("action")
                    seenActions.add(action)
                    return when (action) {
                        "login" -> {
                            if (req.getString("passcode") == "valid-test-pass") {
                                AdminHttpResult(
                                    200,
                                    """{"ok":true,"session_token":"server-session-token-1234567890abcdef","expires_at":"2026-12-01T00:00:00.000Z","must_change_passcode":true}"""
                                )
                            } else {
                                AdminHttpResult(401, """{"ok":false,"error":"Invalid administrator passcode"}""")
                            }
                        }
                        "dashboard_overview" -> {
                            assertEquals("server-session-token-1234567890abcdef", sessionToken)
                            AdminHttpResult(
                                200,
                                """
                                {
                                  "ok": true,
                                  "synced_at": "2026-11-29T12:00:00.000Z",
                                  "stats": {
                                    "total_installations": 12,
                                    "active_devices": 9,
                                    "stable_installations": 8,
                                    "beta_installations": 4,
                                    "new_installations": 3,
                                    "recently_active_devices": 6,
                                    "devices_with_available_location": 5
                                  },
                                  "stable_tracking": {
                                    "channel": "stable",
                                    "latest_published_version": "1.2.0",
                                    "total_installations": 8,
                                    "new_installations": 2,
                                    "active_devices": 6,
                                    "up_to_date_count": 7,
                                    "update_available_count": 1,
                                    "version_breakdown": [{"version":"1.2.0","count":7},{"version":"1.1.0","count":1}]
                                  },
                                  "beta_tracking": {
                                    "channel": "beta",
                                    "latest_published_version": "1.3.0-beta.2",
                                    "total_installations": 4,
                                    "new_installations": 1,
                                    "active_devices": 3,
                                    "up_to_date_count": 4,
                                    "update_available_count": 0,
                                    "version_breakdown": [{"version":"1.3.0-beta.2","count":4}]
                                  }
                                }
                                """.trimIndent()
                            )
                        }
                        "installations" -> AdminHttpResult(
                            200,
                            """
                            {
                              "ok": true,
                              "synced_at": "2026-11-29T12:00:00.000Z",
                              "installations": [
                                {
                                  "installation_id": "11111111-1111-4111-8111-111111111111",
                                  "app_version": "1.2.0",
                                  "app_version_code": 12,
                                  "release_channel": "stable",
                                  "update_status": "up_to_date",
                                  "installed_at": "2026-11-20T10:00:00.000Z",
                                  "last_active_at": "2026-11-29T11:30:00.000Z",
                                  "device_manufacturer": "Google",
                                  "device_model": "Pixel 8",
                                  "android_version": "15",
                                  "android_sdk_int": 35,
                                  "has_location": true,
                                  "location": {
                                    "latitude": 18.5204,
                                    "longitude": 73.8567,
                                    "approximate_location": "Pune, MH",
                                    "location_captured_at": "2026-11-29T11:25:00.000Z"
                                  }
                                }
                              ]
                            }
                            """.trimIndent()
                        )
                        "change_passcode" -> AdminHttpResult(200, """{"ok":true,"passcode_changed":true}""")
                        "logout" -> AdminHttpResult(200, """{"ok":true,"logged_out":true}""")
                        else -> AdminHttpResult(400, """{"ok":false,"error":"Unexpected action"}""")
                    }
                }
            }

            val client = SupabaseAdminClient(
                transport = fakeTransport,
                endpointUrlProvider = { "https://ytrolykqyjqwjwtifxmi.supabase.co/functions/v1/ctecs-admin" },
                publishableKeyProvider = { "sb_publishable_test_key" },
                clockProvider = { nowMs }
            )

            val bad = client.login("wrong")
            assertTrue(bad is AdminResult.Unauthorized)
            assertNull(client.session.value)

            val good = client.login("valid-test-pass")
            assertTrue(good is AdminResult.Success)
            assertNotNull(client.session.value)
            assertTrue(client.session.value!!.mustChangePasscode)

            val dash = client.fetchDashboardSnapshot(AdminDateFilter.LAST_7D, AdminChannelFilter.ALL, "")
            assertTrue(dash is AdminResult.Success)
            val snap = (dash as AdminResult.Success).data
            assertEquals(12, snap.stats.totalInstallations)
            assertEquals(8, snap.stats.stableInstallations)
            assertEquals(4, snap.stats.betaInstallations)
            assertEquals(5, snap.stats.devicesWithAvailableLocation)
            assertEquals("1.2.0", snap.stableTracking.latestPublishedVersion)
            assertEquals("1.3.0-beta.2", snap.betaTracking.latestPublishedVersion)
            assertEquals(1, snap.installations.size)
            assertEquals("Pixel 8", snap.installations[0].deviceModel)
            assertTrue(snap.installations[0].hasLocation)

            val changed = client.changePasscode("valid-test-pass", "NewStrongPass99")
            assertTrue(changed is AdminResult.Success)
            assertFalse(client.session.value!!.mustChangePasscode)

            client.logout()
            assertNull(client.session.value)
            assertTrue(seenActions.contains("logout"))
        }

    @Test
    fun adminPasscodeDialog_submitsEnteredPasscodeToServerCallback() {
        var submittedPasscode: String? = null
        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                AdminPasscodeDialog(
                    isLoading = false,
                    errorMessage = null,
                    sessionNotice = null,
                    onDismiss = {},
                    onSubmitPasscode = { submittedPasscode = it }
                )
            }
        }

        composeRule.onNodeWithTag("admin_passcode_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("admin_passcode_input").performTextInput("ServerVerified123")
        composeRule.onNodeWithTag("admin_passcode_submit_button").performClick()
        assertEquals("ServerVerified123", submittedPasscode)
    }

    @Test
    fun adminDashboardScreen_rendersAmoledDarkMetrics_channelSeparation_andDeviceDetail() {
        val sampleWithLoc = AdminInstallationRecord(
            installationId = "aaaaaaaa-1111-4111-8111-111111111111",
            appVersion = "1.2.0",
            appVersionCode = 12,
            releaseChannel = "stable",
            updateStatus = "up_to_date",
            installedAtIso = "2026-11-20T10:00:00.000Z",
            lastActiveAtIso = "2026-11-29T11:30:00.000Z",
            deviceManufacturer = "Samsung",
            deviceModel = "Galaxy S24",
            androidVersion = "14",
            hasLocation = true,
            location = AdminDeviceLocation(19.076, 72.8777, "Mumbai, MH", 9.0f, "2026-11-29T11:20:00.000Z", 30)
        )
        val sampleNoLoc = AdminInstallationRecord(
            installationId = "bbbbbbbb-2222-4222-8222-222222222222",
            appVersion = "1.3.0-beta.1",
            appVersionCode = 13,
            releaseChannel = "beta",
            updateStatus = "new_install",
            installedAtIso = "2026-11-28T10:00:00.000Z",
            lastActiveAtIso = "2026-11-29T11:45:00.000Z",
            deviceManufacturer = "OnePlus",
            deviceModel = "12R",
            androidVersion = "15",
            hasLocation = false,
            location = null
        )

        val uiState = AdminDashboardUiState(
            snapshot = AdminDashboardSnapshot(
                stats = AdminOverviewStats(
                    totalInstallations = 2,
                    activeDevices = 2,
                    stableInstallations = 1,
                    betaInstallations = 1,
                    newInstallations = 1,
                    recentlyActiveDevices = 2,
                    devicesWithAvailableLocation = 1
                ),
                stableTracking = ChannelTrackingSummary(
                    channel = "stable",
                    latestPublishedVersion = "1.2.0",
                    totalInstallations = 1,
                    activeDevices = 1,
                    upToDateCount = 1,
                    versionBreakdown = listOf(VersionBreakdownItem("1.2.0", 1))
                ),
                betaTracking = ChannelTrackingSummary(
                    channel = "beta",
                    latestPublishedVersion = "1.3.0-beta.1",
                    totalInstallations = 1,
                    newInstallations = 1,
                    activeDevices = 1,
                    upToDateCount = 1,
                    versionBreakdown = listOf(VersionBreakdownItem("1.3.0-beta.1", 1))
                ),
                installations = listOf(sampleWithLoc, sampleNoLoc),
                syncedAtIso = "2026-11-29T12:00:00.000Z"
            ),
            selectedDeviceDetail = sampleNoLoc
        )

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                AdminDashboardScreen(
                    session = AdminSession("tok", "2026-12-01T00:00:00.000Z", Long.MAX_VALUE, mustChangePasscode = false),
                    uiState = uiState,
                    onClose = {},
                    onRefresh = {},
                    onLogout = {},
                    onDateFilterSelected = {},
                    onChannelFilterSelected = {},
                    onSearchQueryChanged = {},
                    onSelectDevice = {},
                    onDismissDeviceDetail = {},
                    onDeleteDeviceLocation = {},
                    onChangePasscode = { _, _ -> },
                    onClearPasscodeStatus = {}
                )
            }
        }

        composeRule.onNodeWithTag("admin_device_detail_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("Location Unavailable").assertExists()
        composeRule.onNodeWithTag("stat_total_installations").assertExists()
        composeRule.onNodeWithTag("stat_stable_installations").assertExists()
        composeRule.onNodeWithTag("stat_beta_installations").assertExists()
        composeRule.onNodeWithTag("stat_devices_with_location").assertExists()
        composeRule.onNodeWithTag("admin_dashboard_list").performScrollToKey("channel_tracking")
        composeRule.onNodeWithTag("admin_stable_tracking_card").assertExists()
        composeRule.onNodeWithTag("admin_beta_tracking_card").assertExists()
    }

    @Test
    fun locationTrackingPrivacyDialog_displaysPurposeAndDeleteControl() {
        var deleteClicked = false
        composeRule.setContent {
            MyApplicationTheme(themeMode = "light") {
                LocationTrackingPrivacyDialog(
                    state = LocationTrackingPrivacyState(
                        isOptedIn = false,
                        hasOsPermission = false,
                        retentionDays = 30
                    ),
                    onDismiss = {},
                    onSetOptIn = {},
                    onPermissionResult = {},
                    onRetentionDaysChanged = {},
                    onDeleteStoredLocation = { deleteClicked = true }
                )
            }
        }

        composeRule.onNodeWithTag("location_privacy_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("location_privacy_opt_in_switch").assertIsDisplayed()
        composeRule.onNodeWithTag("location_privacy_delete_button").performClick()
        assertTrue(deleteClicked)
    }

    @Test
    fun securityAudit_verifiesNoPrivilegedSecretsOrPasscodeInAndroidClient_andValidatesSupabaseAndCiFiles() {
        val projectRoot = findProjectRoot()

        val androidMainDir = File(projectRoot, "app/src/main")
        assertTrue("app/src/main must exist", androidMainDir.exists())
        val forbiddenLiterals = listOf("SUPABASE_SECRET_KEY", "sb_secret_", "sbp_", "Ad7322")
        androidMainDir.walkTopDown()
            .filter { it.isFile && (it.extension in listOf("kt", "java", "xml")) }
            .forEach { file ->
                val text = file.readText()
                forbiddenLiterals.forEach { literal ->
                    assertFalse(
                        "Security violation: '$literal' must never appear in ${file.relativeTo(projectRoot)}",
                        text.contains(literal)
                    )
                }
            }

        val appGradle = File(projectRoot, "app/build.gradle.kts").readText()
        assertTrue(appGradle.contains("""ignoreList.add("SUPABASE_SECRET_KEY")"""))

        val migration005 = File(
            projectRoot,
            "supabase/migrations/20261128000005_ctecs_admin_and_installation_tracking.sql"
        ).readText()
        val requiredTables = listOf(
            "release_channels",
            "app_installations",
            "device_information",
            "installation_activity",
            "device_locations",
            "admin_accounts",
            "admin_sessions"
        )
        requiredTables.forEach { table ->
            assertTrue("Missing table $table", migration005.contains("CREATE TABLE IF NOT EXISTS public.$table"))
            assertTrue(
                "Missing RLS on $table",
                migration005.contains("ALTER TABLE public.$table ENABLE ROW LEVEL SECURITY;")
            )
        }

        val adminFn = File(projectRoot, "supabase/functions/ctecs-admin/index.ts").readText()
        assertTrue(adminFn.contains("pbkdf2_sha256"))
        assertTrue(adminFn.contains("requireAdminSession"))
        assertTrue(adminFn.contains("CTECS_ADMIN_INITIAL_PASSCODE"))
        assertFalse("Must not hardcode bootstrap passcode in Edge Function", adminFn.contains("Ad7322"))
        assertFalse("Must not use wildcard CORS on authenticated admin endpoint", adminFn.contains("Access-Control-Allow-Origin"))

        val releaseYml = File(projectRoot, ".github/workflows/release.yml").readText()
        val envSetupSection = releaseYml.substringAfter("Configure Public Supabase Client Settings")
            .substringBefore("Build Release APK and AAB")
        assertFalse(
            "SUPABASE_SECRET_KEY must never be injected into Android .env build step",
            envSetupSection.contains("secrets.SUPABASE_SECRET_KEY")
        )
        assertTrue(releaseYml.contains("publish_release_channel"))

        val deployYml = File(projectRoot, ".github/workflows/supabase-deploy.yml").readText()
        assertTrue(deployYml.contains("supabase db push"))
        assertTrue(deployYml.contains("supabase functions deploy ctecs-telemetry"))
        assertTrue(deployYml.contains("supabase functions deploy ctecs-admin"))
        assertTrue(deployYml.contains("Verify Deployed Edge Functions Health"))
    }

    private fun findProjectRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").exists()) return dir
            dir = dir.parentFile
        }
        return File(".")
    }
}
