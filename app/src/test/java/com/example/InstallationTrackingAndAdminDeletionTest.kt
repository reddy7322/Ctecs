package com.example

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.test.core.app.ApplicationProvider
import com.example.admin.AdminDashboardSnapshot
import com.example.admin.AdminDashboardUiState
import com.example.admin.AdminDateFilter
import com.example.admin.AdminChannelFilter
import com.example.admin.AdminHttpResult
import com.example.admin.AdminInstallationRecord
import com.example.admin.AdminOverviewStats
import com.example.admin.AdminResult
import com.example.admin.AdminSession
import com.example.admin.AdminSourceFilter
import com.example.admin.AdminTransport
import com.example.admin.AdminUpdateHistoryEntry
import com.example.admin.DeviceEnvironmentInfo
import com.example.admin.DeviceEnvironmentInspector
import com.example.admin.ForegroundLocationSample
import com.example.admin.InstallationSourceCategory
import com.example.admin.InstallationTelemetryManager
import com.example.admin.SupabaseAdminClient
import com.example.admin.TelemetryHttpResult
import com.example.admin.TelemetryTransport
import com.example.admin.TelemetrySyncStatus
import com.example.ui.admin.AdminDashboardScreen
import com.example.ui.theme.MyApplicationTheme
import com.example.update.AppReleaseChannel
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Comprehensive verification suite for:
 * 1. Fresh Google Play Store installation tracking
 * 2. Fresh Direct APK installation tracking
 * 3. GitHub APK installation tracking
 * 4. CTECS Built-in Updater installation tracking
 * 5. Shared APK (WhatsApp, Telegram, Bluetooth) installation tracking
 * 6. APK updates from any source modifying existing record without duplicates
 * 7. Unidentifiable source recorded honestly as "Unknown / Sideloaded"
 * 8. Robolectric ("robolectric") device exclusion
 * 9. "Google sdk_gphone64_arm64" and Android SDK emulator exclusion
 * 10. Genuine physical devices (Samsung, Google Pixel, Xiaomi, OnePlus) never excluded
 * 11. Admin individual and bulk device deletion with confirmation dialogs & stat updates
 * 12. Deleted devices tombstoned (HTTP 410 / INSTALLATION_DELETED) and prevented from reappearing
 * 13. Genuine fresh reinstall generating a brand-new installation ID
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class InstallationTrackingAndAdminDeletionTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var appContext: Application

    @Before
    fun setUp() {
        appContext = ApplicationProvider.getApplicationContext()
        appContext.getSharedPreferences(InstallationTelemetryManager.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun allInstallationSources_areTrackedAccurately_andUnknownSideloadedIsNeverFabricated() = runBlocking {
        val capturedPayloads = mutableListOf<JSONObject>()
        val transport = object : TelemetryTransport {
            override suspend fun post(url: String, publishableKey: String, jsonBody: String): TelemetryHttpResult {
                capturedPayloads.add(JSONObject(jsonBody))
                return TelemetryHttpResult(200, """{"ok":true}""")
            }
        }

        // 1. Fresh Play Store installation
        var currentEnv = DeviceEnvironmentInfo.physicalDevice(
            manufacturer = "Samsung",
            model = "SM-S928B",
            installerPackageName = "com.android.vending"
        )
        val manager = InstallationTelemetryManager(
            context = appContext,
            transport = transport,
            endpointUrlProvider = { "https://ytrolykqyjqwjwtifxmi.supabase.co/functions/v1/ctecs-telemetry" },
            publishableKeyProvider = { "sb_publishable_test_key" },
            deviceEnvironmentProvider = { currentEnv }
        )

        assertTrue(manager.syncInstallation(force = true))
        assertEquals(
            InstallationSourceCategory.GOOGLE_PLAY_STORE.apiValue,
            capturedPayloads.last().getString("installation_source")
        )
        assertEquals("install", capturedPayloads.last().getString("event_type"))

        // 2. Fresh Direct APK installation via Chrome browser download
        appContext.getSharedPreferences(InstallationTelemetryManager.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit()
        currentEnv = DeviceEnvironmentInfo.physicalDevice(
            manufacturer = "OnePlus",
            model = "CPH2581",
            installerPackageName = "com.google.android.packageinstaller",
            initiatingPackageName = "com.android.chrome"
        )
        assertTrue(manager.syncInstallation(force = true))
        assertEquals(
            InstallationSourceCategory.GITHUB_DIRECT_APK.apiValue,
            capturedPayloads.last().getString("installation_source")
        )

        // 3. GitHub APK installation
        appContext.getSharedPreferences(InstallationTelemetryManager.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit()
        currentEnv = DeviceEnvironmentInfo.physicalDevice(
            manufacturer = "Google",
            model = "Pixel 8 Pro",
            brand = "google",
            device = "husky",
            product = "husky",
            hardware = "husky",
            installerPackageName = "com.github.android"
        )
        assertTrue(manager.syncInstallation(force = true))
        assertEquals(
            InstallationSourceCategory.GITHUB_DIRECT_APK.apiValue,
            capturedPayloads.last().getString("installation_source")
        )

        // 4. Shared APK installation (WhatsApp, Telegram, Bluetooth)
        for (sharedPkg in listOf("com.whatsapp", "org.telegram.messenger", "com.android.bluetooth")) {
            appContext.getSharedPreferences(InstallationTelemetryManager.PREFS_NAME, Context.MODE_PRIVATE)
                .edit().clear().commit()
            currentEnv = DeviceEnvironmentInfo.physicalDevice(
                manufacturer = "Xiaomi",
                model = "23127PN0CG",
                installerPackageName = "com.google.android.packageinstaller",
                originatingPackageName = sharedPkg
            )
            assertTrue(manager.syncInstallation(force = true))
            assertEquals(
                "Shared package $sharedPkg must resolve to Shared APK",
                InstallationSourceCategory.SHARED_APK.apiValue,
                capturedPayloads.last().getString("installation_source")
            )
        }

        // 5. Built-in CTECS updater installation
        appContext.getSharedPreferences(InstallationTelemetryManager.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit()
        InstallationTelemetryManager.markBuiltInUpdaterInstallInitiated(appContext, "2.0.0")
        currentEnv = DeviceEnvironmentInfo.physicalDevice(
            installerPackageName = "com.google.android.packageinstaller"
        )
        assertTrue(manager.syncInstallation(force = true))
        assertEquals(
            InstallationSourceCategory.CTECS_BUILTIN_UPDATER.apiValue,
            capturedPayloads.last().getString("installation_source")
        )

        // 6. Unidentifiable installation source -> "Unknown / Sideloaded" (never fabricated)
        appContext.getSharedPreferences(InstallationTelemetryManager.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit()
        currentEnv = DeviceEnvironmentInfo.physicalDevice(
            installerPackageName = "com.google.android.packageinstaller",
            initiatingPackageName = null,
            originatingPackageName = null
        )
        assertTrue(manager.syncInstallation(force = true))
        assertEquals(
            InstallationSourceCategory.UNKNOWN_SIDELOADED.apiValue,
            capturedPayloads.last().getString("installation_source")
        )
    }

    @Test
    fun apkUpdateFromDifferentSource_updatesExistingInstallationId_preservesInstallDate_andTracksHistory() =
        runBlocking {
            val capturedPayloads = mutableListOf<JSONObject>()
            var versionName = "1.0.0"
            var versionCode = 10
            var channel = AppReleaseChannel.STABLE
            var nowMs = 1_730_000_000_000L
            var currentEnv = DeviceEnvironmentInfo.physicalDevice(
                manufacturer = "Samsung",
                model = "Galaxy S24 Ultra",
                installerPackageName = "com.android.vending",
                firstInstallTimeMs = nowMs
            )

            val transport = object : TelemetryTransport {
                override suspend fun post(url: String, publishableKey: String, jsonBody: String): TelemetryHttpResult {
                    capturedPayloads.add(JSONObject(jsonBody))
                    return TelemetryHttpResult(200, """{"ok":true}""")
                }
            }

            val manager = InstallationTelemetryManager(
                context = appContext,
                transport = transport,
                endpointUrlProvider = { "https://ytrolykqyjqwjwtifxmi.supabase.co/functions/v1/ctecs-telemetry" },
                publishableKeyProvider = { "sb_publishable_test_key" },
                appVersionProvider = { versionName },
                appVersionCodeProvider = { versionCode },
                channelProvider = { channel },
                clockProvider = { nowMs },
                deviceEnvironmentProvider = { currentEnv }
            )

            // Initial Play Store installation
            assertTrue(manager.syncInstallation())
            val originalInstallationId = manager.getOrCreateInstallationId()
            val originalInstalledAtIso = manager.getInstalledAtIso()
            assertEquals(1, capturedPayloads.size)
            assertEquals("install", capturedPayloads[0].getString("event_type"))
            assertEquals("Google Play Store", capturedPayloads[0].getString("installation_source"))

            // Upgrade APK via WhatsApp shared APK to v1.1.0-beta.1
            nowMs += 3_600_000L
            versionName = "1.1.0-beta.1"
            versionCode = 11
            channel = AppReleaseChannel.BETA
            currentEnv = currentEnv.copy(
                installerPackageName = "com.google.android.packageinstaller",
                initiatingPackageName = "com.whatsapp",
                lastUpdateTimeMs = nowMs
            )

            assertTrue(manager.syncInstallation())
            assertEquals(2, capturedPayloads.size)
            val updatePayload1 = capturedPayloads[1]
            assertEquals("Installation ID must never duplicate on update", originalInstallationId, updatePayload1.getString("installation_id"))
            assertEquals("Original installed_at timestamp must be preserved", originalInstalledAtIso, updatePayload1.getString("installed_at"))
            assertEquals("upgrade", updatePayload1.getString("event_type"))
            assertEquals("1.0.0", updatePayload1.getString("previous_app_version"))
            assertEquals(10, updatePayload1.getInt("previous_app_version_code"))
            assertEquals("Shared APK", updatePayload1.getString("installation_source"))
            assertEquals("Google Play Store", updatePayload1.getString("previous_installation_source"))
            assertEquals(1, updatePayload1.getInt("update_count"))

            // Second upgrade via CTECS Built-in Updater to v1.2.0 Stable
            nowMs += 3_600_000L
            versionName = "1.2.0"
            versionCode = 12
            channel = AppReleaseChannel.STABLE
            InstallationTelemetryManager.markBuiltInUpdaterInstallInitiated(appContext, "1.2.0")

            assertTrue(manager.syncInstallation())
            assertEquals(3, capturedPayloads.size)
            val updatePayload2 = capturedPayloads[2]
            assertEquals(originalInstallationId, updatePayload2.getString("installation_id"))
            assertEquals(originalInstalledAtIso, updatePayload2.getString("installed_at"))
            assertEquals("1.1.0-beta.1", updatePayload2.getString("previous_app_version"))
            assertEquals(11, updatePayload2.getInt("previous_app_version_code"))
            assertEquals("CTECS Built-in Updater", updatePayload2.getString("installation_source"))
            assertEquals("Shared APK", updatePayload2.getString("previous_installation_source"))
            assertEquals(2, updatePayload2.getInt("update_count"))

            val history = manager.getLocalUpdateHistory()
            assertEquals(2, history.size)
            assertEquals("1.1.0-beta.1", history[0].previousVersion)
            assertEquals("1.2.0", history[0].newVersion)
            assertEquals("CTECS Built-in Updater", history[0].installationSource)
            assertEquals("1.0.0", history[1].previousVersion)
            assertEquals("1.1.0-beta.1", history[1].newVersion)
            assertEquals("Shared APK", history[1].installationSource)
        }

    @Test
    fun testingAndEmulatorDevices_robolectricAndGoogleSdkGphone64Arm64_areCompletelyExcluded_whilePhysicalDevicesPass() =
        runBlocking {
            val capturedPayloads = mutableListOf<JSONObject>()
            val transport = object : TelemetryTransport {
                override suspend fun post(url: String, publishableKey: String, jsonBody: String): TelemetryHttpResult {
                    capturedPayloads.add(JSONObject(jsonBody))
                    return TelemetryHttpResult(200, """{"ok":true}""")
                }
            }

            // 1. Default Robolectric environment ("robolectric") -> MUST BE EXCLUDED
            val defaultRobolectricManager = InstallationTelemetryManager(
                context = appContext,
                transport = transport,
                endpointUrlProvider = { "https://ytrolykqyjqwjwtifxmi.supabase.co/functions/v1/ctecs-telemetry" },
                publishableKeyProvider = { "sb_publishable_test_key" }
            )
            assertTrue("Robolectric runtime must be detected as testing device", defaultRobolectricManager.isTestingOrEmulatorDevice())
            assertFalse("Robolectric must never register on startup", defaultRobolectricManager.syncInstallation(force = true))
            assertEquals(TelemetrySyncStatus.EXCLUDED_TESTING_DEVICE, defaultRobolectricManager.syncStatus.value)
            assertEquals("Zero network requests allowed for Robolectric", 0, capturedPayloads.size)

            // 2. "Google sdk_gphone64_arm64" -> MUST BE EXCLUDED
            val sdkGphoneEnv = DeviceEnvironmentInfo(
                manufacturer = "Google",
                model = "sdk_gphone64_arm64",
                brand = "google",
                device = "emu64a",
                product = "sdk_gphone64_arm64",
                hardware = "ranchu",
                fingerprint = "google/sdk_gphone64_arm64/emu64a:14/UE1A.230829.036.A1/11228894:userdebug/dev-keys",
                androidVersion = "14",
                androidSdkInt = 34,
                isRobolectricRuntime = false
            )
            assertTrue(
                "Google sdk_gphone64_arm64 must be excluded",
                DeviceEnvironmentInspector.isTestingOrEmulatorDevice(sdkGphoneEnv)
            )
            val emulatorManager = InstallationTelemetryManager(
                context = appContext,
                transport = transport,
                endpointUrlProvider = { "https://ytrolykqyjqwjwtifxmi.supabase.co/functions/v1/ctecs-telemetry" },
                publishableKeyProvider = { "sb_publishable_test_key" },
                deviceEnvironmentProvider = { sdkGphoneEnv }
            )
            assertFalse(
                "Google sdk_gphone64_arm64 must never sync or track location",
                emulatorManager.syncInstallation(
                    force = true,
                    optionalForegroundLocation = ForegroundLocationSample(19.076, 72.8777)
                )
            )
            assertEquals(0, capturedPayloads.size)

            // 3. Additional Android SDK emulator configurations (goldfish, vbox86p, Genymotion) -> EXCLUDED
            val genericEmulator = sdkGphoneEnv.copy(
                manufacturer = "Genymotion",
                model = "Custom Phone",
                product = "vbox86p",
                hardware = "vbox86"
            )
            assertTrue(DeviceEnvironmentInspector.isTestingOrEmulatorDevice(genericEmulator))

            // 4. Genuine physical devices (Google Pixel 8 Pro, Samsung Galaxy S24, Xiaomi 14, OnePlus 12) -> NEVER EXCLUDED
            val genuinePhysicalDevices = listOf(
                DeviceEnvironmentInfo.physicalDevice(
                    manufacturer = "Google",
                    model = "Pixel 8 Pro",
                    brand = "google",
                    device = "husky",
                    product = "husky",
                    hardware = "husky",
                    fingerprint = "google/husky/husky:14/UQ1A.240205.004/11269751:user/release-keys"
                ),
                DeviceEnvironmentInfo.physicalDevice(
                    manufacturer = "Samsung",
                    model = "SM-S928B",
                    brand = "samsung",
                    device = "e3q",
                    product = "e3qxeea",
                    hardware = "qcom"
                ),
                DeviceEnvironmentInfo.physicalDevice(
                    manufacturer = "Xiaomi",
                    model = "23127PN0CG",
                    brand = "Xiaomi",
                    device = "houji",
                    product = "houji_global",
                    hardware = "qcom"
                ),
                DeviceEnvironmentInfo.physicalDevice(
                    manufacturer = "OnePlus",
                    model = "CPH2581",
                    brand = "OnePlus",
                    device = "OP5929L1",
                    product = "CPH2581",
                    hardware = "qcom"
                )
            )
            for (physical in genuinePhysicalDevices) {
                assertFalse(
                    "Genuine physical device ${physical.manufacturer} ${physical.model} must NOT be excluded",
                    DeviceEnvironmentInspector.isTestingOrEmulatorDevice(physical)
                )
            }
        }

    @Test
    fun deletedDevice_receives410Tombstone_neverReappearsViaBackgroundSync_andFreshReinstallCreatesNewId() =
        runBlocking {
            var serverReturnsDeletedTombstone = false
            val capturedPayloads = mutableListOf<JSONObject>()
            var firstInstallTimeMs = 1_730_000_000_000L

            val transport = object : TelemetryTransport {
                override suspend fun post(url: String, publishableKey: String, jsonBody: String): TelemetryHttpResult {
                    capturedPayloads.add(JSONObject(jsonBody))
                    return if (serverReturnsDeletedTombstone) {
                        TelemetryHttpResult(
                            statusCode = 410,
                            body = """{"ok":false,"code":"INSTALLATION_DELETED","error":"Installation record was permanently deleted by an administrator."}"""
                        )
                    } else {
                        TelemetryHttpResult(200, """{"ok":true}""")
                    }
                }
            }

            val manager = InstallationTelemetryManager(
                context = appContext,
                transport = transport,
                endpointUrlProvider = { "https://ytrolykqyjqwjwtifxmi.supabase.co/functions/v1/ctecs-telemetry" },
                publishableKeyProvider = { "sb_publishable_test_key" },
                deviceEnvironmentProvider = {
                    DeviceEnvironmentInfo.physicalDevice(firstInstallTimeMs = firstInstallTimeMs)
                }
            )

            // 1. Normal registration succeeds
            assertTrue(manager.syncInstallation(force = true))
            val deletedId = manager.getOrCreateInstallationId()
            assertEquals(1, capturedPayloads.size)

            // 2. Admin deletes device on backend -> next sync returns 410 INSTALLATION_DELETED
            serverReturnsDeletedTombstone = true
            assertFalse(manager.syncInstallation(force = true))
            assertTrue("Installation must be marked revoked locally", manager.isInstallationRevokedByAdmin())
            assertEquals(TelemetrySyncStatus.REVOKED_BY_ADMIN, manager.syncStatus.value)
            assertEquals(2, capturedPayloads.size)

            // 3. Subsequent background syncs or heartbeats are blocked locally and never re-register the deleted ID
            serverReturnsDeletedTombstone = false
            assertFalse("Revoked installation ID must not re-register via background sync", manager.syncInstallation(force = true))
            assertEquals("No network request should be made for a revoked installation ID", 2, capturedPayloads.size)

            // 4. Genuine fresh reinstall (new firstInstallTimeMs / fresh app data) generates a brand-new installation ID
            firstInstallTimeMs += 86_400_000L
            val freshId = manager.resetForFreshReinstall(firstInstallTimeMs)
            assertNotEquals("Fresh reinstall must generate a new installation ID", deletedId, freshId)
            assertFalse(manager.isInstallationRevokedByAdmin())
            assertTrue("Fresh reinstall must be tracked as a new installation", manager.syncInstallation(force = true))
            assertEquals(3, capturedPayloads.size)
            assertEquals(freshId, capturedPayloads.last().getString("installation_id"))
            assertEquals("install", capturedPayloads.last().getString("event_type"))
        }

    @Test
    fun adminClient_supportsIndividualAndBulkDeviceDeletion_andFiltersOutTestingRecords() = runBlocking {
        val deletedSingleIds = mutableListOf<String>()
        val deletedBulkIds = mutableListOf<String>()

        val transport = object : AdminTransport {
            override suspend fun post(
                url: String,
                publishableKey: String,
                sessionToken: String?,
                jsonBody: String
            ): AdminHttpResult {
                val req = JSONObject(jsonBody)
                return when (req.getString("action")) {
                    "login" -> AdminHttpResult(
                        200,
                        """{"ok":true,"session_token":"admin-session-token-1234567890abcdef","expires_at":"2026-12-31T00:00:00.000Z","must_change_passcode":false}"""
                    )
                    "dashboard_overview" -> AdminHttpResult(
                        200,
                        """
                        {
                          "ok": true,
                          "synced_at": "2026-11-30T08:00:00.000Z",
                          "stats": {
                            "total_installations": 2,
                            "active_devices": 2,
                            "stable_installations": 1,
                            "beta_installations": 1,
                            "new_installations": 1,
                            "recently_active_devices": 2,
                            "devices_with_available_location": 0
                          }
                        }
                        """.trimIndent()
                    )
                    "installations" -> AdminHttpResult(
                        200,
                        """
                        {
                          "ok": true,
                          "synced_at": "2026-11-30T08:00:00.000Z",
                          "installations": [
                            {
                              "installation_id": "11111111-1111-4111-8111-111111111111",
                              "app_version": "1.2.0",
                              "app_version_code": 12,
                              "release_channel": "stable",
                              "update_status": "updated",
                              "installation_source": "Google Play Store",
                              "previous_app_version": "1.1.0",
                              "update_count": 1,
                              "installed_at": "2026-11-20T10:00:00.000Z",
                              "last_active_at": "2026-11-30T07:50:00.000Z",
                              "device_manufacturer": "Samsung",
                              "device_model": "Galaxy S24",
                              "android_version": "14"
                            },
                            {
                              "installation_id": "22222222-2222-4222-8222-222222222222",
                              "app_version": "1.3.0-beta.1",
                              "app_version_code": 13,
                              "release_channel": "beta",
                              "update_status": "new_install",
                              "installation_source": "Shared APK",
                              "installed_at": "2026-11-29T10:00:00.000Z",
                              "last_active_at": "2026-11-30T07:55:00.000Z",
                              "device_manufacturer": "Xiaomi",
                              "device_model": "14 Pro",
                              "android_version": "15"
                            },
                            {
                              "installation_id": "99999999-9999-4999-8999-999999999999",
                              "app_version": "1.2.0",
                              "app_version_code": 12,
                              "release_channel": "stable",
                              "update_status": "new_install",
                              "installed_at": "2026-11-29T10:00:00.000Z",
                              "last_active_at": "2026-11-30T07:55:00.000Z",
                              "device_manufacturer": "Google",
                              "device_model": "sdk_gphone64_arm64",
                              "android_version": "14"
                            },
                            {
                              "installation_id": "88888888-8888-4888-8888-888888888888",
                              "app_version": "1.2.0",
                              "app_version_code": 12,
                              "release_channel": "stable",
                              "update_status": "new_install",
                              "installed_at": "2026-11-29T10:00:00.000Z",
                              "last_active_at": "2026-11-30T07:55:00.000Z",
                              "device_manufacturer": "robolectric",
                              "device_model": "robolectric",
                              "android_version": "13"
                            }
                          ]
                        }
                        """.trimIndent()
                    )
                    "delete_device" -> {
                        val id = req.getString("installation_id")
                        deletedSingleIds.add(id)
                        AdminHttpResult(200, """{"ok":true,"deleted_count":1}""")
                    }
                    "delete_devices_bulk" -> {
                        val arr = req.getJSONArray("installation_ids")
                        for (i in 0 until arr.length()) {
                            deletedBulkIds.add(arr.getString(i))
                        }
                        AdminHttpResult(200, """{"ok":true,"deleted_count":${arr.length()}}""")
                    }
                    else -> AdminHttpResult(400, """{"ok":false}""")
                }
            }
        }

        val client = SupabaseAdminClient(
            transport = transport,
            endpointUrlProvider = { "https://ytrolykqyjqwjwtifxmi.supabase.co/functions/v1/ctecs-admin" },
            publishableKeyProvider = { "sb_publishable_test_key" },
            clockProvider = { 1_760_000_000_000L }
        )

        assertTrue(client.login("valid-pass") is AdminResult.Success)
        val snapRes = client.fetchDashboardSnapshot(
            dateFilter = AdminDateFilter.ALL,
            channelFilter = AdminChannelFilter.ALL,
            searchQuery = "",
            sourceFilter = AdminSourceFilter.ALL
        )
        assertTrue(snapRes is AdminResult.Success)
        val snap = (snapRes as AdminResult.Success).data

        // Verify sdk_gphone64_arm64 and robolectric were filtered out
        assertEquals(2, snap.installations.size)
        assertEquals("Google Play Store", snap.installations[0].installationSource)
        assertEquals("Shared APK", snap.installations[1].installationSource)

        // Single device deletion
        val delSingle = client.deleteDevice("11111111-1111-4111-8111-111111111111")
        assertTrue(delSingle is AdminResult.Success)
        assertEquals(listOf("11111111-1111-4111-8111-111111111111"), deletedSingleIds)

        // Bulk device deletion
        val delBulk = client.deleteDevicesBulk(
            listOf(
                "11111111-1111-4111-8111-111111111111",
                "22222222-2222-4222-8222-222222222222"
            )
        )
        assertTrue(delBulk is AdminResult.Success)
        assertEquals(2, (delBulk as AdminResult.Success).data)
        assertEquals(2, deletedBulkIds.size)
    }

    @Test
    fun adminDashboardScreen_supportsSourceBadges_multiSelection_andIndividualAndBulkDeleteConfirmDialogs() {
        val dev1 = AdminInstallationRecord(
            installationId = "11111111-1111-4111-8111-111111111111",
            appVersion = "1.2.0",
            appVersionCode = 12,
            releaseChannel = "stable",
            previousAppVersion = "1.1.0",
            previousAppVersionCode = 11,
            updateStatus = "updated",
            installationSource = "Google Play Store",
            updateCount = 1,
            updateHistory = listOf(
                AdminUpdateHistoryEntry(
                    previousVersion = "1.1.0",
                    previousVersionCode = 11,
                    newVersion = "1.2.0",
                    newVersionCode = 12,
                    releaseChannel = "stable",
                    installationSource = "CTECS Built-in Updater",
                    updatedAtIso = "2026-11-29T10:00:00.000Z"
                )
            ),
            installedAtIso = "2026-11-20T10:00:00.000Z",
            lastActiveAtIso = "2026-11-30T08:00:00.000Z",
            deviceManufacturer = "Samsung",
            deviceModel = "Galaxy S24",
            androidVersion = "14"
        )
        val dev2 = AdminInstallationRecord(
            installationId = "22222222-2222-4222-8222-222222222222",
            appVersion = "1.3.0-beta.1",
            appVersionCode = 13,
            releaseChannel = "beta",
            updateStatus = "new_install",
            installationSource = "GitHub / Direct APK",
            installedAtIso = "2026-11-28T10:00:00.000Z",
            lastActiveAtIso = "2026-11-30T08:05:00.000Z",
            deviceManufacturer = "OnePlus",
            deviceModel = "12",
            androidVersion = "15"
        )

        var deletedId: String? = null
        var bulkDeleteConfirmed = false

        val uiState = AdminDashboardUiState(
            snapshot = AdminDashboardSnapshot(
                stats = AdminOverviewStats(
                    totalInstallations = 2,
                    activeDevices = 2,
                    stableInstallations = 1,
                    betaInstallations = 1
                ),
                installations = listOf(dev1, dev2),
                syncedAtIso = "2026-11-30T08:10:00.000Z"
            ),
            selectedInstallationIds = setOf(dev1.installationId, dev2.installationId),
            devicePendingDeletion = dev1,
            showBulkDeleteConfirm = true
        )

        composeRule.setContent {
            MyApplicationTheme(themeMode = "dark") {
                AdminDashboardScreen(
                    session = AdminSession("tok", "2026-12-01T00:00:00.000Z", Long.MAX_VALUE),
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
                    onClearPasscodeStatus = {},
                    onConfirmDeleteDevice = { deletedId = it },
                    onConfirmBulkDeleteDevices = { bulkDeleteConfirmed = true }
                )
            }
        }

        // Verify individual delete confirmation dialog displays device identity and triggers callback
        composeRule.onNodeWithTag("admin_delete_device_confirm_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("Samsung Galaxy S24").assertIsDisplayed()
        composeRule.onNodeWithTag("admin_delete_device_confirm_button").performClick()
        assertEquals(dev1.installationId, deletedId)

        // Verify bulk delete confirmation dialog displays selected count and triggers callback
        composeRule.onNodeWithTag("admin_bulk_delete_confirm_dialog").assertIsDisplayed()
        composeRule.onNodeWithText("Delete 2 Selected Devices?").assertIsDisplayed()
        composeRule.onNodeWithTag("admin_bulk_delete_confirm_button").performClick()
        assertTrue(bulkDeleteConfirmed)

        // Scroll to installations list and verify bulk selection bar and source badges exist
        composeRule.onNodeWithTag("admin_dashboard_list").performScrollToKey("installations_search")
        composeRule.onNodeWithTag("admin_bulk_selection_bar").assertExists()
        composeRule.onNodeWithTag("admin_bulk_delete_button").assertExists()
    }

    @Test
    fun clearAllInstallationStats_resetsBackendAndLocalEpoch_soInstallationsStartFromNowOnly() = runBlocking {
        // 1. Pre-populate legacy (epoch 1) installation state and stale offline queue
        val legacyPrefs = appContext.getSharedPreferences(InstallationTelemetryManager.PREFS_NAME, Context.MODE_PRIVATE)
        legacyPrefs.edit()
            .putInt("stats_epoch_version", 1)
            .putString("installation_id", "00000000-1111-4111-8111-000000000000")
            .putString("install_token", "legacy_token_00000000000000000000000000000000")
            .putString("installed_at_iso", "2025-01-01T00:00:00.000Z")
            .putString("last_synced_version", "1.0.0")
            .putString("pending_queue_json", """[{"event_type":"active","app_version":"1.0.0"}]""")
            .commit()

        val capturedPayloads = mutableListOf<JSONObject>()
        val nowMs = 1_795_996_800_000L // 2026-11-30T00:00:00.000Z
        val telemetryTransport = object : TelemetryTransport {
            override suspend fun post(url: String, publishableKey: String, jsonBody: String): TelemetryHttpResult {
                capturedPayloads.add(JSONObject(jsonBody))
                return TelemetryHttpResult(200, """{"ok":true}""")
            }
        }

        val manager = InstallationTelemetryManager(
            context = appContext,
            transport = telemetryTransport,
            endpointUrlProvider = { "https://ytrolykqyjqwjwtifxmi.supabase.co/functions/v1/ctecs-telemetry" },
            publishableKeyProvider = { "sb_publishable_test_key" },
            clockProvider = { nowMs },
            deviceEnvironmentProvider = {
                DeviceEnvironmentInfo.physicalDevice(
                    manufacturer = "Samsung",
                    model = "SM-S928B",
                    firstInstallTimeMs = 1_700_000_000_000L // Old OS package install timestamp
                )
            }
        )

        // Verify legacy pre-reset state and offline queue were cleared and installation starts fresh from NOW
        assertEquals(0, manager.getPendingQueueSize())
        val freshId = manager.getOrCreateInstallationId()
        assertNotEquals("00000000-1111-4111-8111-000000000000", freshId)
        assertNotEquals(
            "Installed timestamp must start from now, not the old 2025-01-01 pre-reset date",
            "2025-01-01T00:00:00.000Z",
            manager.getInstalledAtIso()
        )
        assertTrue(manager.getInstalledAtIso().startsWith("2026-"))
        assertTrue(manager.syncInstallation(force = true))
        assertEquals(1, capturedPayloads.size)
        assertEquals("install", capturedPayloads[0].getString("event_type"))
        assertEquals(freshId, capturedPayloads[0].getString("installation_id"))

        // 2. Verify SupabaseAdminClient.resetAllInstallations() sends reset_all_installations
        var resetAllCalled = false
        val adminTransport = object : AdminTransport {
            override suspend fun post(
                url: String,
                publishableKey: String,
                sessionToken: String?,
                jsonBody: String
            ): AdminHttpResult {
                val req = JSONObject(jsonBody)
                return when (req.getString("action")) {
                    "login" -> AdminHttpResult(
                        200,
                        """{"ok":true,"session_token":"admin-session-token-1234567890abcdef","expires_at":"2026-12-31T00:00:00.000Z"}"""
                    )
                    "reset_all_installations" -> {
                        resetAllCalled = true
                        AdminHttpResult(
                            200,
                            """{"ok":true,"cleared_count":5,"reset_at":"2026-11-30T06:00:00.000Z","synced_at":"2026-11-30T06:00:00.000Z"}"""
                        )
                    }
                    else -> AdminHttpResult(400, """{"ok":false}""")
                }
            }
        }

        val adminClient = SupabaseAdminClient(
            transport = adminTransport,
            endpointUrlProvider = { "https://ytrolykqyjqwjwtifxmi.supabase.co/functions/v1/ctecs-admin" },
            publishableKeyProvider = { "sb_publishable_test_key" },
            clockProvider = { nowMs }
        )
        assertTrue(adminClient.login("passcode") is AdminResult.Success)
        val resetRes = adminClient.resetAllInstallations()
        assertTrue(resetRes is AdminResult.Success)
        assertTrue(resetAllCalled)
        assertEquals("2026-11-30T06:00:00.000Z", (resetRes as AdminResult.Success).data)
    }
}

