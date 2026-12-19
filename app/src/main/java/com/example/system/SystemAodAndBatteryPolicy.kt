package com.example.system

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import com.example.navigation.CtecsNavigationTelemetryHub

/**
 * Read-only representation of the Android device's Always-On Display (AOD) configuration.
 * CTECS strictly respects system AOD settings and NEVER writes to system/secure display settings.
 */
enum class DeviceAodStatus(val label: String) {
    ENABLED("ON (Device Managed)"),
    DISABLED("OFF (Device Managed)"),
    UNKNOWN("Managed by Android")
}

data class DeviceAodSnapshot(
    val status: DeviceAodStatus = DeviceAodStatus.UNKNOWN,
    val manufacturer: String = Build.MANUFACTURER ?: "Android",
    val sourceSettingKey: String? = null,
    val isSamsungDevice: Boolean = false
) {
    val isExplicitlyOff: Boolean get() = status == DeviceAodStatus.DISABLED
    val isExplicitlyOn: Boolean get() = status == DeviceAodStatus.ENABLED
}

/**
 * Read-only Android & OEM Always-On Display inspector.
 *
 * Guarantees:
 * - Never writes to `Settings.Secure` or `Settings.System`.
 * - Never enables AOD automatically.
 * - Never forces the screen to stay awake to simulate system AOD.
 * - Supports standard AOSP (`doze_always_on`) as well as Samsung (`aod_mode`),
 *   OnePlus/OPPO (`Setting_AodClockMode`), and Xiaomi/MIUI implementations.
 */
object SystemAodInspector {

    fun inspect(context: Context): DeviceAodSnapshot {
        val manufacturer = (Build.MANUFACTURER ?: "Android").trim().ifBlank { "Android" }
        val isSamsung = manufacturer.equals("samsung", ignoreCase = true)
        val resolver = context.contentResolver

        // 1. Samsung One UI specific AOD keys (read-only)
        if (isSamsung) {
            readSystemInt(resolver, "aod_mode")?.let { value ->
                return DeviceAodSnapshot(
                    status = if (value == 1) DeviceAodStatus.ENABLED else DeviceAodStatus.DISABLED,
                    manufacturer = manufacturer,
                    sourceSettingKey = "system:aod_mode",
                    isSamsungDevice = true
                )
            }
            readSecureInt(resolver, "aod_mode")?.let { value ->
                return DeviceAodSnapshot(
                    status = if (value == 1) DeviceAodStatus.ENABLED else DeviceAodStatus.DISABLED,
                    manufacturer = manufacturer,
                    sourceSettingKey = "secure:aod_mode",
                    isSamsungDevice = true
                )
            }
        }

        // 2. Standard Android AOSP Always-On Display key (Android 8+)
        readSecureInt(resolver, "doze_always_on")?.let { value ->
            return DeviceAodSnapshot(
                status = if (value == 1) DeviceAodStatus.ENABLED else DeviceAodStatus.DISABLED,
                manufacturer = manufacturer,
                sourceSettingKey = "secure:doze_always_on",
                isSamsungDevice = isSamsung
            )
        }

        // 3. Common OEM fallback keys (OnePlus / OPPO / Realme / Xiaomi)
        val oemSecureKeys = listOf("Setting_AodClockMode", "aod_mode", "doze_always_on_mode")
        for (key in oemSecureKeys) {
            readSecureInt(resolver, key)?.let { value ->
                return DeviceAodSnapshot(
                    status = if (value >= 1) DeviceAodStatus.ENABLED else DeviceAodStatus.DISABLED,
                    manufacturer = manufacturer,
                    sourceSettingKey = "secure:$key",
                    isSamsungDevice = isSamsung
                )
            }
        }

        val oemSystemKeys = listOf("aod_mode", "aod_clock_mode")
        for (key in oemSystemKeys) {
            readSystemInt(resolver, key)?.let { value ->
                return DeviceAodSnapshot(
                    status = if (value >= 1) DeviceAodStatus.ENABLED else DeviceAodStatus.DISABLED,
                    manufacturer = manufacturer,
                    sourceSettingKey = "system:$key",
                    isSamsungDevice = isSamsung
                )
            }
        }

        return DeviceAodSnapshot(
            status = DeviceAodStatus.UNKNOWN,
            manufacturer = manufacturer,
            sourceSettingKey = null,
            isSamsungDevice = isSamsung
        )
    }

    /**
     * Builds an Intent to open Android Display / Always-On Display settings ONLY after
     * the user has read the explanation and explicitly approved opening system settings.
     * Never silently modifies any system setting.
     */
    fun buildUserApprovedAodSettingsIntent(context: Context): Intent {
        val pm = context.packageManager
        val isSamsung = (Build.MANUFACTURER ?: "").equals("samsung", ignoreCase = true)

        if (isSamsung) {
            val samsungIntent = Intent().apply {
                setClassName(
                    "com.samsung.android.app.aodservice",
                    "com.samsung.android.app.aodservice.settings.AODSettingsMain"
                )
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (pm != null && samsungIntent.resolveActivity(pm) != null) {
                return samsungIntent
            }
        }

        val displayIntent = Intent(Settings.ACTION_DISPLAY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (pm != null && displayIntent.resolveActivity(pm) != null) {
            return displayIntent
        }

        return Intent(Settings.ACTION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    private fun readSecureInt(resolver: android.content.ContentResolver?, key: String): Int? {
        if (resolver == null) return null
        return try {
            Settings.Secure.getInt(resolver, key)
        } catch (_: Throwable) {
            null
        }
    }

    private fun readSystemInt(resolver: android.content.ContentResolver?, key: String): Int? {
        if (resolver == null) return null
        return try {
            Settings.System.getInt(resolver, key)
        } catch (_: Throwable) {
            null
        }
    }
}

/**
 * Snapshot of actual Android battery, optimization, background service, and memory metrics.
 * Clearly separates real OS measurements from optional conservative CTECS activity estimates.
 */
data class DeviceBatteryPerformanceSnapshot(
    val batteryPercent: Int? = null,
    val chargingStatusLabel: String = "N/A",
    val isCharging: Boolean = false,
    val temperatureCelsius: Float? = null,
    val isIgnoringBatteryOptimizations: Boolean? = null,
    val isPowerSaveMode: Boolean = false,
    val activeBackgroundServices: List<String> = emptyList(),
    val appMemoryUsedMb: Int? = null,
    val appMemoryMaxMb: Int? = null,
    val deviceAodSnapshot: DeviceAodSnapshot = DeviceAodSnapshot()
) {
    val batteryOptimizationLabel: String
        get() = when (isIgnoringBatteryOptimizations) {
            true -> "Unrestricted"
            false -> "Optimized (Android Managed)"
            null -> "N/A"
        }

    val backgroundServiceStatusLabel: String
        get() = if (activeBackgroundServices.isEmpty()) {
            "Idle (0 active)"
        } else {
            "${activeBackgroundServices.size} active (${activeBackgroundServices.joinToString(", ")})"
        }
}

/**
 * Read-only Android battery, Doze/optimization status, memory, and background-service inspector.
 * Never requests battery optimization exemption automatically and never bypasses Android Doze.
 */
object DevicePerformanceInspector {

    fun inspect(context: Context): DeviceBatteryPerformanceSnapshot {
        val appContext = context.applicationContext
        val powerMgr = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val batteryMgr = appContext.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager

        val batteryIntent = try {
            appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        } catch (_: Throwable) {
            null
        }

        val batteryPercent: Int? = run {
            val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            when {
                level >= 0 && scale > 0 -> ((level * 100f) / scale).toInt().coerceIn(0, 100)
                else -> batteryMgr?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                    ?.takeIf { it in 0..100 }
            }
        }

        val statusCode = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = statusCode == BatteryManager.BATTERY_STATUS_CHARGING ||
            statusCode == BatteryManager.BATTERY_STATUS_FULL
        val chargingLabel = when (statusCode) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "Charging"
            BatteryManager.BATTERY_STATUS_FULL -> "Full"
            BatteryManager.BATTERY_STATUS_DISCHARGING -> "Discharging"
            BatteryManager.BATTERY_STATUS_NOT_CHARGING -> "Not Charging"
            else -> if (batteryPercent != null) "Discharging" else "N/A"
        }

        val rawTempTenths = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            ?: Int.MIN_VALUE
        val tempC: Float? = if (rawTempTenths in -200..1000) rawTempTenths / 10f else null

        val ignoringOptimizations: Boolean? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                powerMgr?.isIgnoringBatteryOptimizations(appContext.packageName)
            } catch (_: Throwable) {
                null
            }
        } else {
            null
        }

        val powerSaveMode = try {
            powerMgr?.isPowerSaveMode == true
        } catch (_: Throwable) {
            false
        }

        val activeServices = buildList {
            if (CtecsNavigationTelemetryHub.isServiceRunning.value) add("Live Navigation")
            if (CtecsNavigationTelemetryHub.isKmStoneServiceRunning.value) add("KM Stone Monitor")
        }

        val runtime = Runtime.getRuntime()
        val usedMb = ((runtime.totalMemory() - runtime.freeMemory()).coerceAtLeast(0L) / (1024L * 1024L)).toInt()
        val maxMb = (runtime.maxMemory().coerceAtLeast(0L) / (1024L * 1024L)).toInt().takeIf { it > 0 }

        return DeviceBatteryPerformanceSnapshot(
            batteryPercent = batteryPercent,
            chargingStatusLabel = chargingLabel,
            isCharging = isCharging,
            temperatureCelsius = tempC,
            isIgnoringBatteryOptimizations = ignoringOptimizations,
            isPowerSaveMode = powerSaveMode,
            activeBackgroundServices = activeServices,
            appMemoryUsedMb = if (maxMb != null) usedMb else null,
            appMemoryMaxMb = maxMb,
            deviceAodSnapshot = SystemAodInspector.inspect(appContext)
        )
    }

    /**
     * Conservative, clearly-labeled activity consumption estimate (in % of a typical smartphone battery)
     * derived ONLY from recorded CTECS active screen, GPS tracking, and camera durations.
     * Returns null when no sufficient activity has been recorded so we never fabricate numbers.
     */
    fun estimateCtecsActivityConsumptionPercent(
        screenOnDurationMs: Long,
        gpsTrackingDurationMs: Long,
        cameraUsageDurationMs: Long
    ): Double? {
        val totalRecordedMs = screenOnDurationMs + gpsTrackingDurationMs + cameraUsageDurationMs
        if (totalRecordedMs < 60_000L) return null
        val screenHours = screenOnDurationMs.coerceAtLeast(0L) / 3_600_000.0
        val gpsHours = gpsTrackingDurationMs.coerceAtLeast(0L) / 3_600_000.0
        val cameraHours = cameraUsageDurationMs.coerceAtLeast(0L) / 3_600_000.0
        // Conservative mobile engineering reference rates:
        // Screen UI ~3.5%/hr, shared GPS ~2.2%/hr, Camera sensor/preview ~6.5%/hr
        val estimate = (screenHours * 3.5) + (gpsHours * 2.2) + (cameraHours * 6.5)
        return estimate.coerceAtLeast(0.1)
    }

    /**
     * Opens Android Battery Optimization settings ONLY after explicit user explanation and approval.
     * Uses standard system settings screen (`ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`) so the user
     * remains in full control and CTECS never bypasses Android or OEM battery controls.
     */
    fun buildUserApprovedBatterySettingsIntent(context: Context): Intent {
        val pm = context.packageManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val optIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (pm != null && optIntent.resolveActivity(pm) != null) {
                return optIntent
            }
        }
        val appDetails = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (pm != null && appDetails.resolveActivity(pm) != null) {
            return appDetails
        }
        return Intent(Settings.ACTION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
