package com.example.admin

import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.BuildConfig
import com.example.update.AppReleaseChannel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit

data class TelemetryHttpResult(
    val statusCode: Int,
    val body: String
) {
    val isSuccess: Boolean get() = statusCode in 200..299
    val isDeletedTombstone: Boolean
        get() = statusCode == 410 || body.contains("INSTALLATION_DELETED", ignoreCase = true)
}

interface TelemetryTransport {
    suspend fun post(
        url: String,
        publishableKey: String,
        jsonBody: String
    ): TelemetryHttpResult
}

class OkHttpTelemetryTransport(
    private val client: OkHttpClient = com.example.network.CtecsHttpClient.newBuilder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()
) : TelemetryTransport {
    override suspend fun post(
        url: String,
        publishableKey: String,
        jsonBody: String
    ): TelemetryHttpResult = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(url)
            .post(jsonBody.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("Content-Type", "application/json")
            .header("apikey", publishableKey)
            .header("Authorization", "Bearer $publishableKey")
            .build()

        client.newCall(request).execute().use { resp ->
            TelemetryHttpResult(
                statusCode = resp.code,
                body = resp.body?.string().orEmpty()
            )
        }
    }
}

/**
 * Snapshot of the device build and package installation environment.
 * Can be injected in unit tests to simulate genuine physical hardware (e.g. Samsung,
 * Xiaomi, OnePlus, Google Pixel) as well as Robolectric or Android SDK emulators.
 */
data class DeviceEnvironmentInfo(
    val manufacturer: String,
    val model: String,
    val brand: String,
    val device: String,
    val product: String,
    val hardware: String,
    val fingerprint: String,
    val androidVersion: String,
    val androidSdkInt: Int,
    val isRobolectricRuntime: Boolean,
    val installerPackageName: String? = null,
    val initiatingPackageName: String? = null,
    val originatingPackageName: String? = null,
    val packageSource: Int? = null,
    val firstInstallTimeMs: Long = 0L,
    val lastUpdateTimeMs: Long = 0L,
    val selfPackageName: String = ""
) {
    companion object {
        /**
         * Convenience factory for constructing a genuine physical device environment in tests.
         */
        fun physicalDevice(
            manufacturer: String = "Samsung",
            model: String = "SM-S928B",
            brand: String = "samsung",
            device: String = "e3q",
            product: String = "e3qxeea",
            hardware: String = "qcom",
            fingerprint: String = "samsung/e3qxeea/e3q:14/UP1A.231005.007/S928BXXU1AWM9:user/release-keys",
            androidVersion: String = "14",
            androidSdkInt: Int = 34,
            installerPackageName: String? = "com.android.vending",
            initiatingPackageName: String? = null,
            originatingPackageName: String? = null,
            firstInstallTimeMs: Long = 1_730_000_000_000L,
            lastUpdateTimeMs: Long = 1_730_000_000_000L,
            selfPackageName: String = "com.aistudio.ctecs.app"
        ): DeviceEnvironmentInfo = DeviceEnvironmentInfo(
            manufacturer = manufacturer,
            model = model,
            brand = brand,
            device = device,
            product = product,
            hardware = hardware,
            fingerprint = fingerprint,
            androidVersion = androidVersion,
            androidSdkInt = androidSdkInt,
            isRobolectricRuntime = false,
            installerPackageName = installerPackageName,
            initiatingPackageName = initiatingPackageName,
            originatingPackageName = originatingPackageName,
            firstInstallTimeMs = firstInstallTimeMs,
            lastUpdateTimeMs = lastUpdateTimeMs,
            selfPackageName = selfPackageName
        )
    }
}

data class InstallationSourceResolution(
    val category: InstallationSourceCategory,
    val installerPackage: String?
) {
    val apiValue: String
        get() = category.apiValue
}

object DeviceEnvironmentInspector {

    fun fromCurrentBuild(context: Context): DeviceEnvironmentInfo {
        val pm = context.packageManager
        val pkgName = context.packageName

        var installerPkg: String? = null
        var initiatingPkg: String? = null
        var originatingPkg: String? = null
        var pkgSource: Int? = null

        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val info = pm.getInstallSourceInfo(pkgName)
                installerPkg = info.installingPackageName
                initiatingPkg = info.initiatingPackageName
                originatingPkg = info.originatingPackageName
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pkgSource = info.packageSource
                }
            } else {
                @Suppress("DEPRECATION")
                installerPkg = pm.getInstallerPackageName(pkgName)
            }
        }

        var firstInstallMs = 0L
        var lastUpdateMs = 0L
        runCatching {
            val pInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(pkgName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkgName, 0)
            }
            firstInstallMs = pInfo.firstInstallTime
            lastUpdateMs = pInfo.lastUpdateTime
        }

        val isRobolectricField = listOf(
            Build.FINGERPRINT,
            Build.HARDWARE,
            Build.BRAND,
            Build.DEVICE,
            Build.PRODUCT,
            Build.MODEL,
            Build.MANUFACTURER
        ).any { it?.contains("robolectric", ignoreCase = true) == true }

        val hasRobolectricClass = runCatching {
            Class.forName("org.robolectric.RuntimeEnvironment") != null
        }.getOrDefault(false)

        return DeviceEnvironmentInfo(
            manufacturer = Build.MANUFACTURER?.trim().takeUnless { it.isNullOrBlank() } ?: "Unknown",
            model = Build.MODEL?.trim().takeUnless { it.isNullOrBlank() } ?: "Unknown",
            brand = Build.BRAND?.trim().takeUnless { it.isNullOrBlank() } ?: "Unknown",
            device = Build.DEVICE?.trim().takeUnless { it.isNullOrBlank() } ?: "Unknown",
            product = Build.PRODUCT?.trim().takeUnless { it.isNullOrBlank() } ?: "Unknown",
            hardware = Build.HARDWARE?.trim().takeUnless { it.isNullOrBlank() } ?: "Unknown",
            fingerprint = Build.FINGERPRINT?.trim().takeUnless { it.isNullOrBlank() } ?: "Unknown",
            androidVersion = Build.VERSION.RELEASE?.trim().takeUnless { it.isNullOrBlank() } ?: "Unknown",
            androidSdkInt = Build.VERSION.SDK_INT,
            isRobolectricRuntime = isRobolectricField || hasRobolectricClass,
            installerPackageName = installerPkg,
            initiatingPackageName = initiatingPkg,
            originatingPackageName = originatingPkg,
            packageSource = pkgSource,
            firstInstallTimeMs = firstInstallMs,
            lastUpdateTimeMs = lastUpdateMs,
            selfPackageName = pkgName
        )
    }

    /**
     * Multi-indicator check that reliably detects:
     * 1. Robolectric test environments ("robolectric")
     * 2. "Google sdk_gphone64_arm64" and all sdk_gphone / Google SDK emulator images
     * 3. Android SDK / AVD / QEMU / Genymotion / VirtualBox emulators
     *
     * Never excludes genuine physical devices (Samsung, Google Pixel, Xiaomi, OnePlus,
     * Vivo, Oppo, Realme, Motorola, etc.).
     */
    fun isTestingOrEmulatorDevice(info: DeviceEnvironmentInfo): Boolean {
        val mfg = info.manufacturer.trim().lowercase(Locale.US)
        val model = info.model.trim().lowercase(Locale.US)
        val brand = info.brand.trim().lowercase(Locale.US)
        val device = info.device.trim().lowercase(Locale.US)
        val product = info.product.trim().lowercase(Locale.US)
        val hardware = info.hardware.trim().lowercase(Locale.US)
        val fingerprint = info.fingerprint.trim().lowercase(Locale.US)

        if (info.isRobolectricRuntime) return true
        val allFields = listOf(mfg, model, brand, device, product, hardware, fingerprint)
        if (allFields.any { it.contains("robolectric") }) return true

        if (
            model.contains("sdk_gphone") ||
            model.contains("google_sdk") ||
            model.contains("sdk_pc") ||
            model.contains("android sdk built for") ||
            model == "emulator" ||
            model == "simulator" ||
            product.contains("sdk_gphone") ||
            product == "sdk" ||
            product == "sdk_x86" ||
            product == "sdk_google" ||
            product == "google_sdk" ||
            product == "vbox86p" ||
            product == "emulator" ||
            product == "simulator" ||
            device.contains("sdk_gphone") ||
            device.contains("emulator")
        ) {
            return true
        }

        if (
            hardware == "goldfish" ||
            hardware == "ranchu" ||
            hardware == "vbox86" ||
            hardware.contains("nox") ||
            mfg == "genymotion" ||
            mfg.contains("andywin")
        ) {
            return true
        }

        var emulatorIndicators = 0
        if (brand.startsWith("generic") && device.startsWith("generic")) emulatorIndicators += 2
        if (
            fingerprint.startsWith("generic") ||
            fingerprint.contains("generic/sdk") ||
            fingerprint.contains("sdk_gphone") ||
            fingerprint.contains("vbox86p")
        ) {
            emulatorIndicators += 2
        }
        if (
            fingerprint.startsWith("unknown") &&
            (hardware == "goldfish" || hardware == "ranchu" || product.contains("sdk"))
        ) {
            emulatorIndicators += 2
        }
        if (model.contains("emulator") || product.contains("emulator")) {
            emulatorIndicators += 2
        }

        return emulatorIndicators >= 2
    }

    /**
     * Resolves the real installation source using Android's [InstallSourceInfo] /
     * installer package name and the built-in CTECS updater marker.
     *
     * If the source cannot be reliably identified, records it as
     * [InstallationSourceCategory.UNKNOWN_SIDELOADED] ("Unknown / Sideloaded").
     */
    fun resolveInstallationSource(
        info: DeviceEnvironmentInfo,
        builtInUpdaterInitiated: Boolean = false
    ): InstallationSourceResolution {
        val candidates = listOfNotNull(
            info.originatingPackageName?.trim()?.takeIf { it.isNotEmpty() },
            info.initiatingPackageName?.trim()?.takeIf { it.isNotEmpty() },
            info.installerPackageName?.trim()?.takeIf { it.isNotEmpty() }
        )

        val primaryPkg = info.installerPackageName?.trim()?.takeIf { it.isNotEmpty() }
            ?: candidates.firstOrNull()

        if (builtInUpdaterInitiated) {
            return InstallationSourceResolution(
                category = InstallationSourceCategory.CTECS_BUILTIN_UPDATER,
                installerPackage = info.selfPackageName.takeIf { it.isNotBlank() } ?: primaryPkg
            )
        }

        val selfPkg = info.selfPackageName.trim().lowercase(Locale.US)
        if (
            candidates.any { pkg ->
                val lower = pkg.lowercase(Locale.US)
                (selfPkg.isNotEmpty() && lower == selfPkg) ||
                    lower.startsWith("com.aistudio.ctecs") ||
                    lower.startsWith("com.ctecs")
            }
        ) {
            return InstallationSourceResolution(
                category = InstallationSourceCategory.CTECS_BUILTIN_UPDATER,
                installerPackage = primaryPkg
            )
        }

        val genericPackageInstallers = setOf(
            "com.google.android.packageinstaller",
            "com.android.packageinstaller",
            "com.miui.packageinstaller",
            "com.samsung.android.packageinstaller",
            "com.coloros.phonemanager",
            "com.oplus.appdetail",
            "com.vivo.appfilter"
        )

        val meaningfulPackages = candidates.filterNot {
            genericPackageInstallers.contains(it.lowercase(Locale.US))
        }

        for (pkg in meaningfulPackages) {
            val lower = pkg.lowercase(Locale.US)
            when {
                lower == "com.android.vending" ||
                    lower == "com.google.android.feedback" -> {
                    return InstallationSourceResolution(
                        category = InstallationSourceCategory.GOOGLE_PLAY_STORE,
                        installerPackage = pkg
                    )
                }

                lower == "com.whatsapp" ||
                    lower == "com.whatsapp.w4b" ||
                    lower == "org.telegram.messenger" ||
                    lower == "org.telegram.messenger.web" ||
                    lower == "org.thunderdog.challegram" ||
                    lower == "com.android.bluetooth" ||
                    lower == "com.google.android.bluetooth" ||
                    lower == "com.samsung.android.app.sharelive" ||
                    lower == "com.lenovo.anyshare.gps" ||
                    lower.contains("whatsapp") ||
                    lower.contains("telegram") ||
                    lower.contains("bluetooth") ||
                    lower.contains("quickshare") -> {
                    return InstallationSourceResolution(
                        category = InstallationSourceCategory.SHARED_APK,
                        installerPackage = pkg
                    )
                }

                lower == "com.github.android" ||
                    lower == "com.android.chrome" ||
                    lower == "com.chrome.beta" ||
                    lower == "com.chrome.dev" ||
                    lower == "org.mozilla.firefox" ||
                    lower == "org.mozilla.fenix" ||
                    lower == "com.brave.browser" ||
                    lower == "com.microsoft.emmx" ||
                    lower == "com.sec.android.app.sbrowser" ||
                    lower == "com.opera.browser" ||
                    lower == "com.duckduckgo.mobile.android" ||
                    lower == "com.vivaldi.browser" ||
                    lower == "com.android.browser" ||
                    lower == "com.android.providers.downloads" ||
                    lower == "com.android.providers.downloads.ui" ||
                    lower.contains("github") ||
                    lower.contains("chrome") ||
                    lower.contains("firefox") ||
                    lower.contains("browser") -> {
                    return InstallationSourceResolution(
                        category = InstallationSourceCategory.GITHUB_DIRECT_APK,
                        installerPackage = pkg
                    )
                }

                else -> {
                    return InstallationSourceResolution(
                        category = InstallationSourceCategory.OTHER_INSTALLER,
                        installerPackage = pkg
                    )
                }
            }
        }

        return InstallationSourceResolution(
            category = InstallationSourceCategory.UNKNOWN_SIDELOADED,
            installerPackage = primaryPkg
        )
    }
}

class InstallationTelemetryManager(
    private val context: Context,
    private val transport: TelemetryTransport = OkHttpTelemetryTransport(),
    private val endpointUrlProvider: () -> String = { SupabaseConfig.telemetryFunctionUrl },
    private val publishableKeyProvider: () -> String = { SupabaseConfig.publishableKey },
    private val appVersionProvider: () -> String = { BuildConfig.VERSION_NAME },
    private val appVersionCodeProvider: () -> Int = { BuildConfig.VERSION_CODE },
    private val channelProvider: () -> AppReleaseChannel = { detectDefaultReleaseChannel() },
    private val clockProvider: () -> Long = { System.currentTimeMillis() },
    private val deviceEnvironmentProvider: () -> DeviceEnvironmentInfo = {
        DeviceEnvironmentInspector.fromCurrentBuild(context)
    }
) {
    companion object {
        const val PREFS_NAME = "ctecs_installation_telemetry"
        private const val KEY_INSTALLATION_ID = "installation_id"
        private const val KEY_INSTALL_TOKEN = "install_token"
        private const val KEY_INSTALLED_AT_ISO = "installed_at_iso"
        private const val KEY_FIRST_INSTALL_TIME_MS = "first_install_time_ms"
        private const val KEY_LAST_SYNCED_VERSION = "last_synced_version"
        private const val KEY_LAST_SYNCED_VERSION_CODE = "last_synced_version_code"
        private const val KEY_LAST_SYNCED_CHANNEL = "last_synced_channel"
        private const val KEY_LAST_SYNCED_SOURCE = "last_synced_source"
        private const val KEY_PREVIOUS_VERSION = "previous_app_version"
        private const val KEY_PREVIOUS_VERSION_CODE = "previous_app_version_code"
        private const val KEY_PREVIOUS_SOURCE = "previous_installation_source"
        private const val KEY_UPDATE_COUNT = "update_count"
        private const val KEY_UPDATE_HISTORY_JSON = "update_history_json"
        private const val KEY_LAST_SYNC_EPOCH_MS = "last_sync_epoch_ms"
        private const val KEY_PENDING_QUEUE = "pending_queue_json"

        private const val KEY_LOCATION_OPT_IN = "location_opt_in"
        private const val KEY_LOCATION_RETENTION_DAYS = "location_retention_days"
        private const val KEY_LAST_LOCATION_CAPTURED_ISO = "last_location_captured_iso"
        private const val KEY_LAST_APPROX_LOCATION = "last_approx_location"
        private const val KEY_HAS_STORED_SERVER_LOCATION = "has_stored_server_location"

        private const val KEY_INSTALLATION_REVOKED = "installation_revoked_by_admin"
        private const val KEY_REVOKED_INSTALLATION_ID = "revoked_installation_id"
        private const val KEY_REVOKED_AT_FIRST_INSTALL_MS = "revoked_at_first_install_ms"

        private const val KEY_PENDING_BUILTIN_UPDATER = "pending_builtin_updater_install"
        private const val KEY_PENDING_BUILTIN_UPDATER_VERSION = "pending_builtin_updater_target_version"
        private const val KEY_PENDING_BUILTIN_UPDATER_TS_MS = "pending_builtin_updater_timestamp_ms"
        private const val KEY_STATS_EPOCH_VERSION = "stats_epoch_version"

        /**
         * Global Installation Statistics Epoch Version.
         * Incremented to 2 when clearing all historical installation stats ("start from now only")
         * so any legacy pre-reset pending queue or stale telemetry state is cleared cleanly.
         */
        const val CURRENT_STATS_EPOCH_VERSION = 2

        private const val HEARTBEAT_THROTTLE_MS = 15 * 60 * 1000L
        private const val BUILTIN_UPDATER_WINDOW_MS = 24 * 60 * 60 * 1000L
        private const val MAX_OFFLINE_QUEUE_SIZE = 20

        fun detectDefaultReleaseChannel(): AppReleaseChannel {
            val vName = runCatching { BuildConfig.VERSION_NAME }.getOrDefault("")
            return if (
                vName.contains("beta", ignoreCase = true) ||
                vName.contains("-rc", ignoreCase = true) ||
                vName.contains("alpha", ignoreCase = true)
            ) {
                AppReleaseChannel.BETA
            } else {
                AppReleaseChannel.STABLE
            }
        }

        /**
         * Called by [com.example.update.AppUpdateManager.installApk] right before launching
         * the package installer intent so the next launch after updating is accurately
         * attributed to "CTECS Built-in Updater".
         */
        fun markBuiltInUpdaterInstallInitiated(
            context: Context,
            targetVersionName: String? = null
        ) {
            val sharedPrefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            sharedPrefs.edit()
                .putBoolean(KEY_PENDING_BUILTIN_UPDATER, true)
                .putString(KEY_PENDING_BUILTIN_UPDATER_VERSION, targetVersionName ?: "")
                .putLong(KEY_PENDING_BUILTIN_UPDATER_TS_MS, System.currentTimeMillis())
                .commit()
        }
    }

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val syncMutex = Mutex()

    init {
        ensureCurrentStatsEpoch()
    }

    @Synchronized
    private fun ensureCurrentStatsEpoch() {
        val storedEpoch = prefs.getInt(KEY_STATS_EPOCH_VERSION, 0)
        if (storedEpoch >= CURRENT_STATS_EPOCH_VERSION) return

        // If this is a brand-new preference file with no prior installation_id, simply stamp the epoch.
        val hadLegacyInstallation = !prefs.getString(KEY_INSTALLATION_ID, null).isNullOrBlank() ||
            !prefs.getString(KEY_PENDING_QUEUE, null).isNullOrBlank()
        if (!hadLegacyInstallation) {
            prefs.edit().putInt(KEY_STATS_EPOCH_VERSION, CURRENT_STATS_EPOCH_VERSION).commit()
            return
        }

        // Preserve user location privacy opt-in & retention preference while resetting
        // pre-epoch installation telemetry state so all installation stats start from now only.
        val keepOptIn = prefs.getBoolean(KEY_LOCATION_OPT_IN, false)
        val keepRetention = prefs.getInt(KEY_LOCATION_RETENTION_DAYS, 30).coerceIn(1, 365)
        val nowMs = clockProvider()
        val nowIso = formatIsoUtc(nowMs)
        val env = runCatching { deviceEnvironmentProvider() }.getOrNull()
        val freshId = UUID.randomUUID().toString()
        val freshToken = generateSecureHexToken()

        prefs.edit()
            .clear()
            .putInt(KEY_STATS_EPOCH_VERSION, CURRENT_STATS_EPOCH_VERSION)
            .putString(KEY_INSTALLATION_ID, freshId)
            .putString(KEY_INSTALL_TOKEN, freshToken)
            .putString(KEY_INSTALLED_AT_ISO, nowIso)
            .putLong(KEY_FIRST_INSTALL_TIME_MS, env?.firstInstallTimeMs ?: nowMs)
            .putBoolean(KEY_LOCATION_OPT_IN, keepOptIn)
            .putInt(KEY_LOCATION_RETENTION_DAYS, keepRetention)
            .putBoolean(KEY_INSTALLATION_REVOKED, false)
            .commit()
    }

    private val _syncStatus = MutableStateFlow(TelemetrySyncStatus.IDLE)
    val syncStatus: StateFlow<TelemetrySyncStatus> = _syncStatus.asStateFlow()

    private val _locationPrivacyState = MutableStateFlow(loadInitialPrivacyState())
    val locationPrivacyState: StateFlow<LocationTrackingPrivacyState> =
        _locationPrivacyState.asStateFlow()

    private fun loadInitialPrivacyState(): LocationTrackingPrivacyState {
        return LocationTrackingPrivacyState(
            isOptedIn = prefs.getBoolean(KEY_LOCATION_OPT_IN, false),
            hasOsPermission = hasLocationPermission(),
            retentionDays = prefs.getInt(KEY_LOCATION_RETENTION_DAYS, 30).coerceIn(1, 365),
            lastCapturedAtIso = prefs.getString(KEY_LAST_LOCATION_CAPTURED_ISO, null),
            lastApproximateLocation = prefs.getString(KEY_LAST_APPROX_LOCATION, null),
            hasStoredServerLocation = prefs.getBoolean(KEY_HAS_STORED_SERVER_LOCATION, false)
        )
    }

    fun isTestingOrEmulatorDevice(): Boolean {
        return DeviceEnvironmentInspector.isTestingOrEmulatorDevice(deviceEnvironmentProvider())
    }

    fun isInstallationRevokedByAdmin(): Boolean {
        checkAndHandleFreshReinstallAfterRevocation()
        return prefs.getBoolean(KEY_INSTALLATION_REVOKED, false)
    }

    private fun checkAndHandleFreshReinstallAfterRevocation() {
        if (!prefs.getBoolean(KEY_INSTALLATION_REVOKED, false)) return
        val env = deviceEnvironmentProvider()
        val revokedFirstInstallMs = prefs.getLong(KEY_REVOKED_AT_FIRST_INSTALL_MS, 0L)
        if (
            env.firstInstallTimeMs > 0L &&
            revokedFirstInstallMs > 0L &&
            env.firstInstallTimeMs > revokedFirstInstallMs
        ) {
            resetForFreshReinstall(env.firstInstallTimeMs)
        }
    }

    /**
     * Handles a genuine fresh application reinstall or a global stats reset ("start from now only"),
     * generating a brand-new installation ID and setting the installation timestamp to now.
     */
    @Synchronized
    fun resetForFreshReinstall(newFirstInstallTimeMs: Long = clockProvider()): String {
        val newId = UUID.randomUUID().toString()
        val newToken = generateSecureHexToken()
        val nowMs = clockProvider()
        val nowIso = formatIsoUtc(nowMs)
        val keepOptIn = prefs.getBoolean(KEY_LOCATION_OPT_IN, false)
        val keepRetention = prefs.getInt(KEY_LOCATION_RETENTION_DAYS, 30).coerceIn(1, 365)

        prefs.edit()
            .clear()
            .putInt(KEY_STATS_EPOCH_VERSION, CURRENT_STATS_EPOCH_VERSION)
            .putString(KEY_INSTALLATION_ID, newId)
            .putString(KEY_INSTALL_TOKEN, newToken)
            .putString(KEY_INSTALLED_AT_ISO, nowIso)
            .putLong(KEY_FIRST_INSTALL_TIME_MS, if (newFirstInstallTimeMs > 0L) newFirstInstallTimeMs else nowMs)
            .putBoolean(KEY_LOCATION_OPT_IN, keepOptIn)
            .putInt(KEY_LOCATION_RETENTION_DAYS, keepRetention)
            .putBoolean(KEY_INSTALLATION_REVOKED, false)
            .commit()

        _syncStatus.value = TelemetrySyncStatus.IDLE
        return newId
    }

    fun hasLocationPermission(): Boolean {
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

    fun refreshPermissionState() {
        _locationPrivacyState.value = _locationPrivacyState.value.copy(
            hasOsPermission = hasLocationPermission()
        )
    }

    fun setLocationOptIn(enabled: Boolean, retentionDays: Int? = null) {
        val nextRetention = (retentionDays ?: _locationPrivacyState.value.retentionDays).coerceIn(1, 365)
        prefs.edit()
            .putBoolean(KEY_LOCATION_OPT_IN, enabled)
            .putInt(KEY_LOCATION_RETENTION_DAYS, nextRetention)
            .commit()
        _locationPrivacyState.value = _locationPrivacyState.value.copy(
            isOptedIn = enabled,
            retentionDays = nextRetention,
            hasOsPermission = hasLocationPermission(),
            statusMessage = if (enabled) "Foreground location sharing enabled." else "Location sharing disabled."
        )
    }

    fun updateRetentionDays(days: Int) {
        val clamped = days.coerceIn(1, 365)
        prefs.edit().putInt(KEY_LOCATION_RETENTION_DAYS, clamped).commit()
        _locationPrivacyState.value = _locationPrivacyState.value.copy(
            retentionDays = clamped,
            statusMessage = "Location retention set to $clamped days."
        )
    }

    @Synchronized
    fun getOrCreateInstallationId(): String {
        checkAndHandleFreshReinstallAfterRevocation()
        val existing = prefs.getString(KEY_INSTALLATION_ID, null)
        if (!existing.isNullOrBlank()) return existing

        val env = deviceEnvironmentProvider()
        val newId = UUID.randomUUID().toString()
        val nowMs = clockProvider()
        val installedIso = formatIsoUtc(nowMs)

        prefs.edit()
            .putInt(KEY_STATS_EPOCH_VERSION, CURRENT_STATS_EPOCH_VERSION)
            .putString(KEY_INSTALLATION_ID, newId)
            .putString(KEY_INSTALLED_AT_ISO, installedIso)
            .putLong(KEY_FIRST_INSTALL_TIME_MS, if (env.firstInstallTimeMs > 0L) env.firstInstallTimeMs else nowMs)
            .commit()
        return newId
    }

    @Synchronized
    fun getOrCreateInstallToken(): String {
        val existing = prefs.getString(KEY_INSTALL_TOKEN, null)
        if (!existing.isNullOrBlank() && existing.length >= 32) return existing
        val token = generateSecureHexToken()
        prefs.edit().putString(KEY_INSTALL_TOKEN, token).commit()
        return token
    }

    private fun generateSecureHexToken(): String {
        val bytes = ByteArray(24)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun getInstalledAtIso(): String {
        val existing = prefs.getString(KEY_INSTALLED_AT_ISO, null)
        if (!existing.isNullOrBlank()) return existing
        val nowIso = formatIsoUtc(clockProvider())
        prefs.edit().putString(KEY_INSTALLED_AT_ISO, nowIso).commit()
        return nowIso
    }

    fun resolveCurrentInstallationSource(
        env: DeviceEnvironmentInfo = deviceEnvironmentProvider()
    ): InstallationSourceResolution {
        val pendingBuiltIn = prefs.getBoolean(KEY_PENDING_BUILTIN_UPDATER, false)
        val pendingTs = prefs.getLong(KEY_PENDING_BUILTIN_UPDATER_TS_MS, 0L)
        val nowMs = clockProvider()
        val isRecentBuiltInUpdater = pendingBuiltIn &&
            (pendingTs <= 0L || (nowMs - pendingTs) <= BUILTIN_UPDATER_WINDOW_MS)

        return DeviceEnvironmentInspector.resolveInstallationSource(
            info = env,
            builtInUpdaterInitiated = isRecentBuiltInUpdater
        )
    }

    fun getLocalUpdateHistory(): List<AdminUpdateHistoryEntry> {
        val raw = prefs.getString(KEY_UPDATE_HISTORY_JSON, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    add(
                        AdminUpdateHistoryEntry(
                            previousVersion = obj.optString("previous_version", ""),
                            previousVersionCode = obj.optInt("previous_version_code", -1).takeIf { it > 0 },
                            newVersion = obj.optString("new_version", ""),
                            newVersionCode = obj.optInt("new_version_code", -1).takeIf { it > 0 },
                            releaseChannel = obj.optString("release_channel", "stable"),
                            installationSource = obj.optString(
                                "installation_source",
                                InstallationSourceCategory.UNKNOWN_SIDELOADED.apiValue
                            ),
                            previousInstallationSource = obj.optString("previous_installation_source", "")
                                .takeIf { it.isNotBlank() },
                            updatedAtIso = obj.optString("updated_at", "")
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun getPendingQueueSize(): Int {
        val raw = prefs.getString(KEY_PENDING_QUEUE, null) ?: return 0
        return runCatching { JSONArray(raw).length() }.getOrDefault(0)
    }

    suspend fun syncInstallation(
        force: Boolean = false,
        optionalForegroundLocation: ForegroundLocationSample? = null
    ): Boolean = syncMutex.withLock {
        val env = deviceEnvironmentProvider()

        // 1. Strictly exclude Robolectric, Google sdk_gphone64_arm64, and Android SDK emulators
        if (DeviceEnvironmentInspector.isTestingOrEmulatorDevice(env)) {
            prefs.edit().remove(KEY_PENDING_QUEUE).commit()
            _syncStatus.value = TelemetrySyncStatus.EXCLUDED_TESTING_DEVICE
            return@withLock false
        }

        // 2. Prevent admin-deleted installation IDs from ever re-registering via background sync
        if (isInstallationRevokedByAdmin()) {
            prefs.edit().remove(KEY_PENDING_QUEUE).commit()
            _syncStatus.value = TelemetrySyncStatus.REVOKED_BY_ADMIN
            return@withLock false
        }

        val endpoint = endpointUrlProvider().trim()
        val pubKey = publishableKeyProvider().trim()
        if (!endpoint.startsWith("https://") || pubKey.isBlank()) {
            _syncStatus.value = TelemetrySyncStatus.DISABLED
            return@withLock false
        }

        val nowMs = clockProvider()
        val nowIso = formatIsoUtc(nowMs)
        val installationId = getOrCreateInstallationId()
        val installToken = getOrCreateInstallToken()
        val currentVersion = appVersionProvider().trim().ifBlank { "1.0.0" }
        val currentVersionCode = appVersionCodeProvider()
        val currentChannel = if (channelProvider() == AppReleaseChannel.BETA) "beta" else "stable"
        val sourceResolution = resolveCurrentInstallationSource(env)

        // Flush pending offline queue first if any, so KEY_LAST_SYNCED_VERSION and
        // KEY_LAST_SYNC_EPOCH_MS reflect any just-flushed install/upgrade payload.
        val flushedOffline = flushPendingQueueLocked(endpoint, pubKey, env)
        if (isInstallationRevokedByAdmin()) {
            _syncStatus.value = TelemetrySyncStatus.REVOKED_BY_ADMIN
            return@withLock false
        }

        val lastVersion = prefs.getString(KEY_LAST_SYNCED_VERSION, null)
        val lastVersionCode = prefs.getInt(KEY_LAST_SYNCED_VERSION_CODE, -1)
        val lastChannel = prefs.getString(KEY_LAST_SYNCED_CHANNEL, null)
        val lastSource = prefs.getString(KEY_LAST_SYNCED_SOURCE, null)
        val lastSyncMs = prefs.getLong(KEY_LAST_SYNC_EPOCH_MS, 0L)

        val isFirstInstall = lastVersion.isNullOrBlank()
        val isVersionChanged = !isFirstInstall && (
            lastVersion != currentVersion ||
                (lastVersionCode > 0 && lastVersionCode != currentVersionCode)
            )
        val isChannelChanged = !isFirstInstall && lastChannel != currentChannel
        val isThrottleElapsed = (nowMs - lastSyncMs) >= HEARTBEAT_THROTTLE_MS

        val canAttachLocation = _locationPrivacyState.value.isOptedIn &&
            hasLocationPermission() &&
            optionalForegroundLocation != null &&
            isValidCoordinate(optionalForegroundLocation.latitude, optionalForegroundLocation.longitude)

        if (!force && !isFirstInstall && !isVersionChanged && !isChannelChanged && !isThrottleElapsed && !canAttachLocation) {
            if (getPendingQueueSize() > 0) {
                _syncStatus.value = TelemetrySyncStatus.QUEUED_OFFLINE
                return@withLock false
            }
            _syncStatus.value = TelemetrySyncStatus.SYNCED
            return@withLock flushedOffline
        }

        val eventType = when {
            isFirstInstall -> "install"
            isVersionChanged -> "upgrade"
            isChannelChanged -> "channel_change"
            canAttachLocation -> "location_opt_in"
            else -> "active"
        }

        var previousVersion = prefs.getString(KEY_PREVIOUS_VERSION, null)
        var previousVersionCode = prefs.getInt(KEY_PREVIOUS_VERSION_CODE, -1).takeIf { it > 0 }
        var previousSource = prefs.getString(KEY_PREVIOUS_SOURCE, null)
        var updateCount = prefs.getInt(KEY_UPDATE_COUNT, 0)
        val historyArray = runCatching {
            JSONArray(prefs.getString(KEY_UPDATE_HISTORY_JSON, "[]") ?: "[]")
        }.getOrDefault(JSONArray())

        if (isVersionChanged) {
            previousVersion = lastVersion
            previousVersionCode = lastVersionCode.takeIf { it > 0 }
            previousSource = lastSource
            updateCount += 1

            val newEntry = JSONObject().apply {
                put("previous_version", lastVersion)
                if (lastVersionCode > 0) put("previous_version_code", lastVersionCode)
                put("new_version", currentVersion)
                put("new_version_code", currentVersionCode)
                put("release_channel", currentChannel)
                put("installation_source", sourceResolution.apiValue)
                if (!lastSource.isNullOrBlank()) {
                    put("previous_installation_source", lastSource)
                }
                put("updated_at", nowIso)
            }
            val updatedArr = JSONArray()
            updatedArr.put(newEntry)
            for (i in 0 until minOf(historyArray.length(), 24)) {
                updatedArr.put(historyArray.getJSONObject(i))
            }
            prefs.edit()
                .putString(KEY_PREVIOUS_VERSION, previousVersion)
                .putInt(KEY_PREVIOUS_VERSION_CODE, previousVersionCode ?: -1)
                .putString(KEY_PREVIOUS_SOURCE, previousSource)
                .putInt(KEY_UPDATE_COUNT, updateCount)
                .putString(KEY_UPDATE_HISTORY_JSON, updatedArr.toString())
                .commit()
        }

        val effectiveInstallationSource = when {
            sourceResolution.category != InstallationSourceCategory.UNKNOWN_SIDELOADED ->
                sourceResolution.apiValue
            !lastSource.isNullOrBlank() ->
                lastSource
            else ->
                InstallationSourceCategory.UNKNOWN_SIDELOADED.apiValue
        }

        val payload = buildSyncPayload(
            env = env,
            installationId = installationId,
            installToken = installToken,
            appVersion = currentVersion,
            appVersionCode = currentVersionCode,
            releaseChannel = currentChannel,
            eventType = eventType,
            installationSource = effectiveInstallationSource,
            previousInstallationSource = previousSource,
            installerPackage = sourceResolution.installerPackage,
            previousAppVersion = previousVersion,
            previousAppVersionCode = previousVersionCode,
            updateCount = updateCount,
            locationSample = if (canAttachLocation) optionalForegroundLocation else null
        )

        _syncStatus.value = TelemetrySyncStatus.SYNCING

        return@withLock try {
            val result = transport.post(endpoint, pubKey, payload.toString())
            if (result.isDeletedTombstone) {
                markInstallationRevokedLocally(installationId, env.firstInstallTimeMs)
                _syncStatus.value = TelemetrySyncStatus.REVOKED_BY_ADMIN
                return@withLock false
            }

            if (result.isSuccess) {
                val editor = prefs.edit()
                    .putString(KEY_LAST_SYNCED_VERSION, currentVersion)
                    .putInt(KEY_LAST_SYNCED_VERSION_CODE, currentVersionCode)
                    .putString(KEY_LAST_SYNCED_CHANNEL, currentChannel)
                    .putString(KEY_LAST_SYNCED_SOURCE, effectiveInstallationSource)
                    .putLong(KEY_LAST_SYNC_EPOCH_MS, nowMs)
                    .putBoolean(KEY_PENDING_BUILTIN_UPDATER, false)

                if (canAttachLocation && optionalForegroundLocation != null) {
                    val capturedIso = formatIsoUtc(optionalForegroundLocation.capturedAtEpochMs)
                    editor.putString(KEY_LAST_LOCATION_CAPTURED_ISO, capturedIso)
                    editor.putString(KEY_LAST_APPROX_LOCATION, optionalForegroundLocation.approximateLocation)
                    editor.putBoolean(KEY_HAS_STORED_SERVER_LOCATION, true)
                    _locationPrivacyState.value = _locationPrivacyState.value.copy(
                        lastCapturedAtIso = capturedIso,
                        lastApproximateLocation = optionalForegroundLocation.approximateLocation,
                        hasStoredServerLocation = true
                    )
                }
                editor.commit()
                _syncStatus.value = TelemetrySyncStatus.SYNCED
                true
            } else {
                enqueueOfflinePayloadLocked(payload, eventType)
                _syncStatus.value = TelemetrySyncStatus.QUEUED_OFFLINE
                false
            }
        } catch (_: Exception) {
            enqueueOfflinePayloadLocked(payload, eventType)
            _syncStatus.value = TelemetrySyncStatus.QUEUED_OFFLINE
            false
        }
    }

    suspend fun deleteStoredLocation(): Boolean = syncMutex.withLock {
        if (isTestingOrEmulatorDevice() || isInstallationRevokedByAdmin()) {
            return@withLock false
        }
        val endpoint = endpointUrlProvider().trim()
        val pubKey = publishableKeyProvider().trim()
        if (!endpoint.startsWith("https://") || pubKey.isBlank()) return@withLock false

        _locationPrivacyState.value = _locationPrivacyState.value.copy(isSyncing = true)
        val payload = JSONObject().apply {
            put("action", "delete_location")
            put("installation_id", getOrCreateInstallationId())
            put("install_token", getOrCreateInstallToken())
        }

        return@withLock try {
            val res = transport.post(endpoint, pubKey, payload.toString())
            if (res.isSuccess) {
                prefs.edit()
                    .remove(KEY_LAST_LOCATION_CAPTURED_ISO)
                    .remove(KEY_LAST_APPROX_LOCATION)
                    .putBoolean(KEY_HAS_STORED_SERVER_LOCATION, false)
                    .commit()
                _locationPrivacyState.value = _locationPrivacyState.value.copy(
                    lastCapturedAtIso = null,
                    lastApproximateLocation = null,
                    hasStoredServerLocation = false,
                    isSyncing = false,
                    statusMessage = "Stored location deleted from server."
                )
                true
            } else {
                _locationPrivacyState.value = _locationPrivacyState.value.copy(
                    isSyncing = false,
                    statusMessage = "Could not delete server location right now."
                )
                false
            }
        } catch (_: Exception) {
            _locationPrivacyState.value = _locationPrivacyState.value.copy(
                isSyncing = false,
                statusMessage = "Offline — try deleting stored location when connected."
            )
            false
        }
    }

    private fun markInstallationRevokedLocally(
        installationId: String,
        firstInstallTimeMs: Long
    ) {
        prefs.edit()
            .putBoolean(KEY_INSTALLATION_REVOKED, true)
            .putString(KEY_REVOKED_INSTALLATION_ID, installationId)
            .putLong(KEY_REVOKED_AT_FIRST_INSTALL_MS, firstInstallTimeMs)
            .remove(KEY_PENDING_QUEUE)
            .commit()
    }

    private fun buildSyncPayload(
        env: DeviceEnvironmentInfo,
        installationId: String,
        installToken: String,
        appVersion: String,
        appVersionCode: Int,
        releaseChannel: String,
        eventType: String,
        installationSource: String,
        previousInstallationSource: String?,
        installerPackage: String?,
        previousAppVersion: String?,
        previousAppVersionCode: Int?,
        updateCount: Int,
        locationSample: ForegroundLocationSample?
    ): JSONObject {
        val retentionDays = _locationPrivacyState.value.retentionDays.coerceIn(1, 365)
        return JSONObject().apply {
            put("action", "sync_installation")
            put("event_id", UUID.randomUUID().toString())
            put("installation_id", installationId)
            put("install_token", installToken)
            put("installed_at", getInstalledAtIso())
            put("app_version", appVersion)
            put("app_version_code", appVersionCode)
            put("release_channel", releaseChannel)
            put("event_type", eventType)
            put("installation_source", installationSource)
            if (!previousInstallationSource.isNullOrBlank()) {
                put("previous_installation_source", previousInstallationSource)
            }
            if (!installerPackage.isNullOrBlank()) {
                put("installer_package", installerPackage)
            }
            if (!previousAppVersion.isNullOrBlank()) {
                put("previous_app_version", previousAppVersion)
            }
            if (previousAppVersionCode != null && previousAppVersionCode > 0) {
                put("previous_app_version_code", previousAppVersionCode)
            }
            put("update_count", updateCount)
            put("device_manufacturer", env.manufacturer)
            put("device_model", env.model)
            put("device_brand", env.brand)
            put("device_name", env.device)
            put("device_product", env.product)
            put("device_hardware", env.hardware)
            put("device_fingerprint", env.fingerprint)
            put("android_version", env.androidVersion)
            put("android_sdk_int", env.androidSdkInt)
            put("is_physical_device", true)
            put("is_testing_device", false)
            put(
                "device",
                JSONObject().apply {
                    put("manufacturer", env.manufacturer)
                    put("model", env.model)
                    put("brand", env.brand)
                    put("device", env.device)
                    put("product", env.product)
                    put("hardware", env.hardware)
                    put("fingerprint", env.fingerprint)
                    put("android_version", env.androidVersion)
                    put("android_sdk_int", env.androidSdkInt)
                    put("is_physical_device", true)
                }
            )
            if (locationSample != null) {
                put(
                    "location",
                    JSONObject().apply {
                        put("consent_granted", true)
                        put("latitude", locationSample.latitude)
                        put("longitude", locationSample.longitude)
                        locationSample.accuracyMeters?.let { put("accuracy_meters", it.toDouble()) }
                        locationSample.approximateLocation?.takeIf { it.isNotBlank() }?.let {
                            put("approximate_location", it)
                        }
                        put("captured_at", formatIsoUtc(locationSample.capturedAtEpochMs))
                        put("retention_days", retentionDays)
                    }
                )
            }
        }
    }

    private fun enqueueOfflinePayloadLocked(payload: JSONObject, eventType: String) {
        val raw = prefs.getString(KEY_PENDING_QUEUE, null)
        val existing = if (!raw.isNullOrBlank()) {
            runCatching { JSONArray(raw) }.getOrDefault(JSONArray())
        } else {
            JSONArray()
        }

        val newVersion = payload.optString("app_version", "")
        val newChannel = payload.optString("release_channel", "")

        val filtered = JSONArray()
        for (i in 0 until existing.length()) {
            val item = existing.optJSONObject(i) ?: continue
            val itemEvent = item.optString("event_type", "")
            val itemVersion = item.optString("app_version", "")
            val itemChannel = item.optString("release_channel", "")
            // Deduplicate routine "active" heartbeats or duplicate offline install/upgrade events for the same version & channel
            val isDuplicateActive = eventType == "active" && itemEvent == "active"
            val isDuplicateSameState = itemEvent == eventType &&
                itemVersion == newVersion &&
                itemChannel == newChannel
            if (isDuplicateActive || isDuplicateSameState) {
                continue
            }
            filtered.put(item)
        }
        filtered.put(payload)

        val trimmed = JSONArray()
        val start = (filtered.length() - MAX_OFFLINE_QUEUE_SIZE).coerceAtLeast(0)
        for (i in start until filtered.length()) {
            trimmed.put(filtered.getJSONObject(i))
        }
        prefs.edit().putString(KEY_PENDING_QUEUE, trimmed.toString()).commit()
    }

    private suspend fun flushPendingQueueLocked(
        endpoint: String,
        pubKey: String,
        env: DeviceEnvironmentInfo
    ): Boolean {
        val raw = prefs.getString(KEY_PENDING_QUEUE, null) ?: return true
        if (raw.isBlank()) return true

        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return true
        if (arr.length() == 0) return true

        val remaining = JSONArray()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            try {
                val res = transport.post(endpoint, pubKey, item.toString())
                if (res.isDeletedTombstone) {
                    val id = item.optString("installation_id", getOrCreateInstallationId())
                    markInstallationRevokedLocally(id, env.firstInstallTimeMs)
                    return false
                }
                if (!res.isSuccess) {
                    remaining.put(item)
                } else {
                    prefs.edit()
                        .putString(KEY_LAST_SYNCED_VERSION, item.optString("app_version"))
                        .putInt(KEY_LAST_SYNCED_VERSION_CODE, item.optInt("app_version_code", -1))
                        .putString(KEY_LAST_SYNCED_CHANNEL, item.optString("release_channel"))
                        .putString(
                            KEY_LAST_SYNCED_SOURCE,
                            item.optString(
                                "installation_source",
                                InstallationSourceCategory.UNKNOWN_SIDELOADED.apiValue
                            )
                        )
                        .putLong(KEY_LAST_SYNC_EPOCH_MS, clockProvider())
                        .commit()
                }
            } catch (_: Exception) {
                remaining.put(item)
            }
        }

        if (remaining.length() == 0) {
            prefs.edit().remove(KEY_PENDING_QUEUE).commit()
            return true
        } else {
            prefs.edit().putString(KEY_PENDING_QUEUE, remaining.toString()).commit()
            return false
        }
    }

    private fun isValidCoordinate(lat: Double, lon: Double): Boolean {
        if (!lat.isFinite() || !lon.isFinite()) return false
        if (lat == 0.0 && lon == 0.0) return false
        return lat in -90.0..90.0 && lon in -180.0..180.0
    }

    private fun formatIsoUtc(epochMs: Long): String {
        return SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date(epochMs))
    }
}
