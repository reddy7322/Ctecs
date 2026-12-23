package com.example.camera.thermal

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Matrix
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

/**
 * Pluggable vendor SDK backend for genuine external/integrated thermal cameras
 * (e.g., FLIR Mobile SDK, Seek Thermal SDK, Topdon/InfiRay Thermal SDK, HIKMICRO, Guide/MobIR).
 *
 * Implementations MUST emit only authentic radiometric frames from real sensor hardware.
 */
interface ThermalSdkAdapter {
    val adapterName: String
    val supportsVideo: Boolean

    fun findBuiltInSensor(context: Context): ThermalSensorInfo? = null

    fun startBuiltIn(
        context: Context,
        onFrame: (ThermalRawFrame) -> Unit,
        onError: (String) -> Unit
    ): Boolean = false

    fun canHandle(device: UsbDevice): Boolean

    fun start(
        context: Context,
        device: UsbDevice,
        onFrame: (ThermalRawFrame) -> Unit,
        onError: (String) -> Unit
    ): Boolean

    fun stop()
}

/**
 * Genuine Android USB Host thermal camera detector and radiometric frame controller.
 *
 * - Scans real USB devices via [UsbManager] and listens for attach/detach/permission broadcasts.
 * - Identifies known thermal imaging camera vendors and UVC/vendor-specific thermal interfaces.
 * - Dispatches real radiometric frames through registered [ThermalSdkAdapter] implementations on
 *   a background dispatcher using reusable pixel/bitmap buffers.
 * - NEVER fabricates, simulates, randomizes, or RGB-estimates temperature values. When no
 *   compatible sensor/SDK adapter is streaming, status explicitly reports OFFLINE or SDK_REQUIRED.
 */
class ThermalHardwareManager(
    context: Context
) {
    private val appContext = context.applicationContext
    private val usbManager = appContext.getSystemService(Context.USB_SERVICE) as? UsbManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val adapters = mutableListOf<ThermalSdkAdapter>()
    private val frameSequence = AtomicLong(0L)

    private var isStarted = false
    private var activeAdapter: ThermalSdkAdapter? = null
    private var activeDeviceName: String? = null
    private var reusablePixels: IntArray? = null
    private var reusableBitmap: Bitmap? = null
    private var lastRawFrame: ThermalRawFrame? = null

    private val _uiState = MutableStateFlow(ThermalUiState())
    val uiState: StateFlow<ThermalUiState> = _uiState.asStateFlow()

    private val permissionAction = "${appContext.packageName}.THERMAL_USB_PERMISSION"

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            val device: UsbDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
            }
            when (action) {
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    scanConnectedDevices()
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    if (device != null && device.deviceName == activeDeviceName) {
                        stopActiveAdapter()
                    }
                    scanConnectedDevices()
                }
                permissionAction -> {
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    if (granted && device != null) {
                        connectDevice(device)
                    } else {
                        _uiState.update {
                            it.copy(
                                status = ThermalSensorStatus.PERMISSION_REQUIRED,
                                statusDetail = "USB permission denied for thermal camera",
                                measurement = null,
                                latestBitmap = null,
                                canCapturePhoto = false,
                                canRecordVideo = false
                            )
                        }
                    }
                }
            }
        }
    }

    /**
     * Registers a genuine vendor SDK adapter before or during active scanning.
     */
    fun registerAdapter(adapter: ThermalSdkAdapter) {
        synchronized(adapters) {
            if (adapters.none { it.adapterName == adapter.adapterName }) {
                adapters.add(adapter)
            }
        }
        if (isStarted) {
            scanConnectedDevices()
        }
    }

    fun startMonitoring() {
        if (isStarted) {
            scanConnectedDevices()
            return
        }
        isStarted = true
        val filter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            addAction(permissionAction)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(usbReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                appContext.registerReceiver(usbReceiver, filter)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "USB broadcast receiver registration unavailable", t)
        }
        scanConnectedDevices()
    }

    fun stopMonitoring() {
        if (!isStarted) return
        isStarted = false
        stopActiveAdapter()
        try {
            appContext.unregisterReceiver(usbReceiver)
        } catch (_: Throwable) {
            // Receiver may already be unregistered
        }
    }

    fun release() {
        stopMonitoring()
        reusableBitmap?.let { if (!it.isRecycled) it.recycle() }
        reusableBitmap = null
        reusablePixels = null
        lastRawFrame = null
        scope.cancel()
    }

    fun scanConnectedDevices() {
        // 1. Prefer a verified built-in thermal sensor adapter if available (never RGB cameras)
        if (tryConnectBuiltInSensor()) {
            return
        }

        // 2. Otherwise inspect real external USB-C devices via UsbManager
        val manager = usbManager
        if (manager == null) {
            if (activeAdapter != null) stopActiveAdapter()
            setOfflineState("USB Host not supported on this device")
            return
        }
        val deviceList = try {
            manager.deviceList.values.toList()
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to enumerate USB devices", t)
            if (activeAdapter != null) stopActiveAdapter()
            setOfflineState("USB enumeration unavailable")
            return
        }

        val thermalDevice = deviceList.firstOrNull { isPotentialThermalDevice(it) }
        if (thermalDevice == null) {
            if (activeAdapter != null) {
                stopActiveAdapter()
            }
            setOfflineState(null)
            return
        }

        val info = buildSensorInfo(thermalDevice)
        if (!manager.hasPermission(thermalDevice)) {
            _uiState.update {
                it.copy(
                    status = ThermalSensorStatus.PERMISSION_REQUIRED,
                    statusDetail = "Tap to grant USB access to ${info.displayLabel}",
                    sensorInfo = info,
                    measurement = null,
                    latestBitmap = null,
                    canCapturePhoto = false,
                    canRecordVideo = false
                )
            }
            return
        }

        connectDevice(thermalDevice)
    }

    fun requestPermissionForDetectedDevice() {
        val manager = usbManager ?: return
        val device = try {
            manager.deviceList.values.firstOrNull { isPotentialThermalDevice(it) }
        } catch (_: Throwable) {
            null
        } ?: run {
            scanConnectedDevices()
            return
        }

        if (manager.hasPermission(device)) {
            connectDevice(device)
            return
        }

        try {
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_UPDATE_CURRENT
            }
            val pendingIntent = PendingIntent.getBroadcast(
                appContext,
                REQUEST_CODE_USB_PERMISSION,
                Intent(permissionAction).setPackage(appContext.packageName),
                flags
            )
            manager.requestPermission(device, pendingIntent)
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to request USB permission", t)
            _uiState.update {
                it.copy(
                    status = ThermalSensorStatus.ERROR,
                    statusDetail = t.localizedMessage ?: "USB permission request failed"
                )
            }
        }
    }

    private fun tryConnectBuiltInSensor(): Boolean {
        val match = synchronized(adapters) {
            adapters.firstNotNullOfOrNull { adapter ->
                val info = try {
                    adapter.findBuiltInSensor(appContext)
                } catch (_: Throwable) {
                    null
                }
                if (info != null) adapter to info else null
            }
        } ?: return false

        val (adapter, info) = match
        if (activeAdapter === adapter && activeDeviceName == BUILT_IN_DEVICE_KEY) {
            return true
        }
        stopActiveAdapter()

        activeAdapter = adapter
        activeDeviceName = BUILT_IN_DEVICE_KEY
        _uiState.update {
            it.copy(
                status = ThermalSensorStatus.CONNECTING,
                statusDetail = "Initializing ${info.displayLabel}…",
                sensorInfo = info.copy(
                    supportsVideo = adapter.supportsVideo,
                    adapterName = adapter.adapterName
                ),
                measurement = null,
                latestBitmap = null,
                canCapturePhoto = false,
                canRecordVideo = false
            )
        }

        val started = try {
            adapter.startBuiltIn(
                context = appContext,
                onFrame = { frame -> processIncomingRawFrame(frame) },
                onError = { err ->
                    stopActiveAdapter()
                    _uiState.update {
                        it.copy(
                            status = ThermalSensorStatus.ERROR,
                            statusDetail = err,
                            measurement = null,
                            latestBitmap = null,
                            canCapturePhoto = false,
                            canRecordVideo = false
                        )
                    }
                }
            )
        } catch (t: Throwable) {
            Log.e(TAG, "Built-in thermal SDK adapter start failed", t)
            false
        }

        if (!started) {
            stopActiveAdapter()
            _uiState.update {
                it.copy(
                    status = ThermalSensorStatus.ERROR,
                    statusDetail = "Unable to open built-in thermal sensor ${info.displayLabel}",
                    measurement = null,
                    latestBitmap = null,
                    canCapturePhoto = false,
                    canRecordVideo = false
                )
            }
            return false
        }
        return true
    }

    private fun connectDevice(device: UsbDevice) {
        val info = buildSensorInfo(device)
        val adapter = synchronized(adapters) {
            adapters.firstOrNull { it.canHandle(device) }
        }

        if (adapter == null) {
            stopActiveAdapter()
            _uiState.update {
                it.copy(
                    status = ThermalSensorStatus.SDK_REQUIRED,
                    statusDetail = "Connected ${info.displayLabel} — vendor thermal SDK adapter required for live radiometric feed",
                    sensorInfo = info,
                    measurement = null,
                    latestBitmap = null,
                    canCapturePhoto = false,
                    canRecordVideo = false
                )
            }
            return
        }

        if (activeAdapter === adapter && activeDeviceName == device.deviceName) {
            return
        }
        stopActiveAdapter()

        activeAdapter = adapter
        activeDeviceName = device.deviceName
        _uiState.update {
            it.copy(
                status = ThermalSensorStatus.CONNECTING,
                statusDetail = "Initializing ${info.displayLabel}…",
                sensorInfo = info.copy(
                    supportsVideo = adapter.supportsVideo,
                    adapterName = adapter.adapterName
                ),
                measurement = null,
                latestBitmap = null,
                canCapturePhoto = false,
                canRecordVideo = false
            )
        }

        val started = try {
            adapter.start(
                context = appContext,
                device = device,
                onFrame = { frame -> processIncomingRawFrame(frame) },
                onError = { err ->
                    stopActiveAdapter()
                    _uiState.update {
                        it.copy(
                            status = ThermalSensorStatus.ERROR,
                            statusDetail = err,
                            measurement = null,
                            latestBitmap = null,
                            canCapturePhoto = false,
                            canRecordVideo = false
                        )
                    }
                }
            )
        } catch (t: Throwable) {
            Log.e(TAG, "Thermal SDK adapter start failed", t)
            false
        }

        if (!started) {
            stopActiveAdapter()
            _uiState.update {
                it.copy(
                    status = ThermalSensorStatus.ERROR,
                    statusDetail = "Unable to open thermal stream on ${info.displayLabel}"
                )
            }
        }
    }

    private fun stopActiveAdapter() {
        try {
            activeAdapter?.stop()
        } catch (t: Throwable) {
            Log.w(TAG, "Error stopping thermal adapter", t)
        }
        activeAdapter = null
        activeDeviceName = null
        lastRawFrame = null
    }

    private fun setOfflineState(detail: String?) {
        _uiState.update {
            it.copy(
                status = ThermalSensorStatus.OFFLINE,
                statusDetail = detail,
                sensorInfo = null,
                measurement = null,
                latestBitmap = null,
                frameWidth = 0,
                frameHeight = 0,
                canCapturePhoto = false,
                canRecordVideo = false
            )
        }
    }

    /**
     * Updates the live target crosshair position in normalized displayed frame coordinates `[0f, 1f]`
     * and immediately recalculates the spot temperature if a real frame is cached.
     */
    fun updateTargetPoint(normalizedX: Float, normalizedY: Float) {
        val clamped = ThermalPoint(normalizedX.coerceIn(0f, 1f), normalizedY.coerceIn(0f, 1f))
        _uiState.update { it.copy(targetPoint = clamped) }
        val frame = lastRawFrame
        if (frame != null && _uiState.value.isStreaming) {
            scope.launch { processIncomingRawFrame(frame) }
        }
    }

    fun toggleTemperatureUnit() {
        _uiState.update { current ->
            val nextUnit = current.unit.toggle()
            current.copy(
                unit = nextUnit,
                measurement = current.measurement?.copy(unit = nextUnit)
            )
        }
    }

    fun cyclePalette() {
        _uiState.update { it.copy(palette = it.palette.next()) }
        val frame = lastRawFrame
        if (frame != null && _uiState.value.isStreaming) {
            scope.launch { processIncomingRawFrame(frame) }
        }
    }

    fun toggleRangeMode() {
        _uiState.update { current ->
            val nextMode = if (current.rangeMode == ThermalRangeMode.AUTO) {
                ThermalRangeMode.MANUAL
            } else {
                ThermalRangeMode.AUTO
            }
            val baseMin = current.measurement?.minTempC ?: current.manualMinTempC
            val baseMax = current.measurement?.maxTempC ?: current.manualMaxTempC
            current.copy(
                rangeMode = nextMode,
                manualMinTempC = if (nextMode == ThermalRangeMode.MANUAL && baseMax > baseMin) baseMin else current.manualMinTempC,
                manualMaxTempC = if (nextMode == ThermalRangeMode.MANUAL && baseMax > baseMin) baseMax else current.manualMaxTempC
            )
        }
        val frame = lastRawFrame
        if (frame != null && _uiState.value.isStreaming) {
            scope.launch { processIncomingRawFrame(frame) }
        }
    }

    fun updateManualRange(minTempC: Float, maxTempC: Float) {
        if (!minTempC.isFinite() || !maxTempC.isFinite() || maxTempC <= minTempC + 0.5f) return
        _uiState.update {
            it.copy(
                rangeMode = ThermalRangeMode.MANUAL,
                manualMinTempC = minTempC,
                manualMaxTempC = maxTempC
            )
        }
        val frame = lastRawFrame
        if (frame != null && _uiState.value.isStreaming) {
            scope.launch { processIncomingRawFrame(frame) }
        }
    }

    /**
     * Captures a standalone immutable bitmap + synchronized [ThermalMeasurement] from the latest
     * real thermal frame. Returns `null` when no live thermal sensor is streaming.
     */
    fun captureCurrentThermalFrame(): ThermalRenderedFrame? {
        val state = _uiState.value
        val src = state.latestBitmap ?: return null
        val fresh = state.getFreshMeasurement() ?: return null
        if (!state.isStreaming || src.isRecycled) return null

        val oriented = rotateAndMirrorBitmap(src, state.frameRotationDegrees, state.isMirrored)
        val copy = if (oriented === src) {
            src.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            oriented
        }
        return ThermalRenderedFrame(
            bitmap = copy,
            measurement = fresh,
            frameSequence = state.frameSequence
        )
    }

    internal fun processIncomingRawFrame(frame: ThermalRawFrame) {
        if (!frame.isValid) return
        scope.launch {
            lastRawFrame = frame
            val snapshotState = _uiState.value
            val count = frame.width * frame.height
            var minVal = Float.POSITIVE_INFINITY
            var maxVal = Float.NEGATIVE_INFINITY
            var minIdx = -1
            var maxIdx = -1
            var sum = 0.0
            var validCount = 0

            val temps = frame.temperaturesCelsius
            for (i in 0 until count) {
                val t = temps[i]
                if (t.isFinite()) {
                    if (t < minVal) {
                        minVal = t
                        minIdx = i
                    }
                    if (t > maxVal) {
                        maxVal = t
                        maxIdx = i
                    }
                    sum += t
                    validCount++
                }
            }

            if (validCount == 0) {
                lastRawFrame = null
                _uiState.update {
                    it.copy(
                        status = ThermalSensorStatus.ERROR,
                        statusDetail = "Invalid thermal temperature data",
                        measurement = null,
                        latestBitmap = null,
                        canCapturePhoto = false,
                        canRecordVideo = false
                    )
                }
                return@launch
            }

            val avgVal = (sum / validCount).toFloat()
            val spotVal = ThermalCoordinateMapper.sampleTemperatureAt(frame, snapshotState.targetPoint)
            val minPoint = if (minIdx >= 0) {
                ThermalCoordinateMapper.sensorPixelToDisplayedNormalized(
                    col = minIdx % frame.width,
                    row = minIdx / frame.width,
                    frameWidth = frame.width,
                    frameHeight = frame.height,
                    rotationDegrees = frame.sensorRotationDegrees,
                    isMirrored = frame.isMirrored
                )
            } else null
            val maxPoint = if (maxIdx >= 0) {
                ThermalCoordinateMapper.sensorPixelToDisplayedNormalized(
                    col = maxIdx % frame.width,
                    row = maxIdx / frame.width,
                    frameWidth = frame.width,
                    frameHeight = frame.height,
                    rotationDegrees = frame.sensorRotationDegrees,
                    isMirrored = frame.isMirrored
                )
            } else null

            val rangeMin = if (snapshotState.rangeMode == ThermalRangeMode.MANUAL) {
                snapshotState.manualMinTempC
            } else {
                minVal
            }
            val rangeMax = if (snapshotState.rangeMode == ThermalRangeMode.MANUAL) {
                snapshotState.manualMaxTempC
            } else {
                maxVal
            }

            val (bmp, pixels) = ThermalPaletteMapper.renderBitmap(
                frame = frame,
                palette = snapshotState.palette,
                minTempC = rangeMin,
                maxTempC = rangeMax,
                reusableBitmap = reusableBitmap,
                reusablePixels = reusablePixels
            )
            reusableBitmap = bmp
            reusablePixels = pixels

            val measurement = ThermalMeasurement(
                spotTempC = spotVal,
                minTempC = minVal,
                maxTempC = maxVal,
                avgTempC = avgVal,
                spotPoint = snapshotState.targetPoint,
                minPoint = minPoint,
                maxPoint = maxPoint,
                unit = snapshotState.unit,
                timestampMs = frame.timestampMs,
                sensorInfo = snapshotState.sensorInfo?.copy(
                    sensorWidth = frame.width,
                    sensorHeight = frame.height
                ),
                palette = snapshotState.palette,
                rangeMode = snapshotState.rangeMode
            )

            val seq = frameSequence.incrementAndGet()
            _uiState.update { current ->
                current.copy(
                    status = ThermalSensorStatus.STREAMING,
                    statusDetail = null,
                    sensorInfo = current.sensorInfo?.copy(
                        sensorWidth = frame.width,
                        sensorHeight = frame.height
                    ),
                    measurement = measurement,
                    frameWidth = frame.width,
                    frameHeight = frame.height,
                    frameRotationDegrees = frame.sensorRotationDegrees,
                    isMirrored = frame.isMirrored,
                    latestBitmap = bmp,
                    frameSequence = seq,
                    canCapturePhoto = true,
                    canRecordVideo = current.sensorInfo?.supportsVideo == true,
                    lastUpdatedMs = frame.timestampMs
                )
            }
        }
    }

    private fun rotateAndMirrorBitmap(src: Bitmap, rotationDegrees: Int, mirrored: Boolean): Bitmap {
        val normRot = ((rotationDegrees % 360) + 360) % 360
        if (normRot == 0 && !mirrored) return src
        val matrix = Matrix().apply {
            if (mirrored) postScale(-1f, 1f)
            if (normRot != 0) postRotate(normRot.toFloat())
        }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
    }

    private fun isPotentialThermalDevice(device: UsbDevice): Boolean {
        if (device.vendorId in KNOWN_THERMAL_VENDOR_IDS) return true
        // Also inspect USB interfaces for UVC video class (14) combined with known thermal product naming
        val label = listOfNotNull(device.manufacturerName, device.productName)
            .joinToString(" ")
            .lowercase()
        val hasThermalHint = THERMAL_NAME_HINTS.any { label.contains(it) }
        if (hasThermalHint) return true

        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            if (intf.interfaceClass == UsbConstants.USB_CLASS_VIDEO && hasThermalHint) {
                return true
            }
        }
        return false
    }

    private fun buildSensorInfo(device: UsbDevice): ThermalSensorInfo {
        var isUvc = false
        for (i in 0 until device.interfaceCount) {
            if (device.getInterface(i).interfaceClass == UsbConstants.USB_CLASS_VIDEO) {
                isUvc = true
                break
            }
        }
        val mfg = device.manufacturerName?.takeIf { it.isNotBlank() }
            ?: KNOWN_THERMAL_VENDOR_NAMES[device.vendorId].orEmpty()
        return ThermalSensorInfo(
            vendorId = device.vendorId,
            productId = device.productId,
            deviceName = device.deviceName,
            manufacturer = mfg,
            model = device.productName.orEmpty(),
            isUvcCompatible = isUvc
        )
    }

    companion object {
        private const val TAG = "ThermalHardwareManager"
        private const val BUILT_IN_DEVICE_KEY = "__built_in_thermal_sensor__"
        private const val REQUEST_CODE_USB_PERMISSION = 4207

        // Genuine dedicated USB Vendor IDs for major Android USB-C thermal camera families
        val KNOWN_THERMAL_VENDOR_IDS = setOf(
            0x09CB, // FLIR Systems (FLIR ONE / Lepton)
            0x289D, // Seek Thermal
            0x3474, // InfiRay / Xinfrared / Topdon TC series
            0x2BDF, // HIKMICRO
            0x04B4, // Cypress-bridged Guide / MobIR thermal cameras
            0x1E4E  // PureThermal / GroupGets FLIR Lepton USB board
        )

        private val KNOWN_THERMAL_VENDOR_NAMES = mapOf(
            0x09CB to "FLIR",
            0x289D to "Seek Thermal",
            0x3474 to "InfiRay/Topdon",
            0x2BDF to "HIKMICRO",
            0x04B4 to "Guide/MobIR",
            0x1E4E to "PureThermal"
        )

        private val THERMAL_NAME_HINTS = listOf(
            "thermal", "flir", "seek", "lepton", "infiray", "xinfrared",
            "topdon", "hikmicro", "mobir", "guide", "therm", "ir cam", "p2 pro", "tc001"
        )
    }
}
