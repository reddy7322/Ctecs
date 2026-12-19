package com.example.location

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import com.example.model.GeoPoint
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume

data class GpsValidationResult(
    val isValid: Boolean,
    val isFresh: Boolean,
    val fixAgeMs: Long,
    val reason: String
)

enum class LocationStatus {
    IDLE,
    ACQUIRING,
    READY,
    POOR_ACCURACY,
    STALE,
    PERMISSION_DENIED,
    DISABLED
}

data class LocationState(
    val point: GeoPoint? = null,
    val accuracy: Float = 0f,
    val bearing: Float? = null,
    val speed: Float? = null,
    val altitude: Double = 0.0,
    val status: LocationStatus = LocationStatus.IDLE,
    val lastFixTime: Long = 0L
) {
    val isUsable: Boolean
        get() = point != null && (status == LocationStatus.READY || status == LocationStatus.POOR_ACCURACY)

    fun isFresh(nowMs: Long = System.currentTimeMillis(), maxAgeMs: Long = LocationTracker.DEFAULT_GPS_FRESH_AGE_MS): Boolean {
        if (!isUsable || lastFixTime <= 0L) return false
        return (nowMs - lastFixTime).coerceAtLeast(0L) <= maxAgeMs
    }
}

class LocationTracker(private val context: Context) {

    private val _locationState = MutableStateFlow(LocationState())
    val locationState: StateFlow<LocationState> = _locationState.asStateFlow()

    private val appContext = context.applicationContext
    private val fusedClient: FusedLocationProviderClient =
        LocationServices.getFusedLocationProviderClient(appContext)
    private val locationManager =
        appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager

    @Volatile
    private var isTracking = false

    private val trackerLock = Any()

    private val _isTrackingFlow = MutableStateFlow(false)
    val isTrackingFlow: StateFlow<Boolean> = _isTrackingFlow.asStateFlow()

    private val _activeListenerCount = MutableStateFlow(0)
    val activeListenerCount: StateFlow<Int> = _activeListenerCount.asStateFlow()

    @Volatile
    private var highFrequencyMode = false

    @Volatile
    private var isStationaryMode = false

    @Volatile
    private var currentIntervalMs = ACTIVE_INTERVAL_MS

    private var stationaryAnchorLat: Double? = null
    private var stationaryAnchorLng: Double? = null
    private var stationarySinceMs: Long = 0L

    private val lastCallbackMillis = AtomicLong(0L)
    private val latestAcceptedFixTimeMs = AtomicLong(0L)
    private val stallRecoveries = AtomicLong(0L)

    companion object {
        const val DEFAULT_GPS_FRESH_AGE_MS = 20_000L
        const val MAX_LIVE_LOCATION_AGE_MS = 25_000L
        const val MAX_ACCEPTABLE_LAST_LOCATION_AGE_MS = 30_000L
        const val MAX_LAST_LOCATION_FALLBACK_ACCURACY_M = 35.0f
        const val ACTIVE_INTERVAL_MS = 1_000L
        const val ACTIVE_MIN_INTERVAL_MS = 500L
        const val STATIONARY_INTERVAL_MS = 3_500L
        const val STATIONARY_MIN_INTERVAL_MS = 1_500L
        const val STATIONARY_DWELL_MS = 30_000L
        const val STATIONARY_SPEED_THRESHOLD_MPS = 0.15f // ~0.54 km/h — never treats 1 km/h slow walking as stationary
        const val MOVEMENT_WAKE_SPEED_MPS = 0.20f // ~0.72 km/h — wakes active 1Hz polling immediately on slow walking
        const val STATIONARY_DISPLACEMENT_METRES = 0.85 // wakes active 1Hz polling on genuine slow-walking displacement even when speed is null/0

        fun isValidCoordinate(lat: Double, lng: Double): Boolean {
            if (lat.isNaN() || lng.isNaN() || lat.isInfinite() || lng.isInfinite()) return false
            if (lat !in -90.0..90.0 || lng !in -180.0..180.0) return false
            if (lat == 0.0 && lng == 0.0) return false
            return true
        }
    }

    fun getStallRecoveriesCount(): Long = stallRecoveries.get()

    fun getCurrentPollingIntervalMs(): Long = currentIntervalMs

    fun isStationaryPowerSaveActive(): Boolean = isStationaryMode

    fun isTrackingActive(): Boolean = isTracking

    /**
     * Forces active 1Hz polling during precision capture/survey screens.
     * When disabled, allows automatic stationary step-down to save battery while vehicle is parked.
     */
    fun setHighFrequencyMode(enabled: Boolean) {
        if (highFrequencyMode == enabled) return
        highFrequencyMode = enabled
        if (enabled && isStationaryMode) {
            switchPollingInterval(stationary = false)
        }
    }

    fun validateLocationState(
        state: LocationState = _locationState.value,
        maxFreshAgeMs: Long = DEFAULT_GPS_FRESH_AGE_MS,
        nowMs: Long = System.currentTimeMillis()
    ): GpsValidationResult {
        val pt = state.point
        if (pt == null) {
            return GpsValidationResult(
                isValid = false,
                isFresh = false,
                fixAgeMs = -1L,
                reason = "No GPS fix available"
            )
        }
        if (!isValidCoordinate(pt.latitude, pt.longitude)) {
            return GpsValidationResult(
                isValid = false,
                isFresh = false,
                fixAgeMs = -1L,
                reason = "Invalid GPS coordinates"
            )
        }
        if (state.accuracy.isNaN() || state.accuracy < 0f) {
            return GpsValidationResult(
                isValid = false,
                isFresh = false,
                fixAgeMs = -1L,
                reason = "Invalid GPS accuracy"
            )
        }
        val fixAgeMs = if (state.lastFixTime > 0L) (nowMs - state.lastFixTime).coerceAtLeast(0L) else Long.MAX_VALUE
        val isFresh = state.status != LocationStatus.STALE &&
            state.lastFixTime > 0L && fixAgeMs <= maxFreshAgeMs
        val statusReason = when {
            state.status == LocationStatus.PERMISSION_DENIED -> "Location permission denied"
            state.status == LocationStatus.DISABLED -> "GPS provider disabled"
            state.status == LocationStatus.STALE -> "GPS signal lost / stale"
            !isFresh -> "Stale GPS fix (${fixAgeMs / 1000L}s old)"
            state.accuracy > 25f -> "Low GPS accuracy (±${state.accuracy.toInt()}m)"
            else -> "GPS fix valid (±${state.accuracy.toInt()}m)"
        }
        return GpsValidationResult(
            isValid = true,
            isFresh = isFresh && state.status != LocationStatus.PERMISSION_DENIED && state.status != LocationStatus.DISABLED,
            fixAgeMs = fixAgeMs,
            reason = statusReason
        )
    }

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val locations = result.locations
            if (locations.isNotEmpty()) {
                // Process every valid fix in chronological order so small walking fixes are never dropped
                val ordered = if (locations.size > 1) locations.sortedBy { it.time } else locations
                for (loc in ordered) {
                    handleNewLocation(loc)
                }
            } else {
                result.lastLocation?.let { handleNewLocation(it) }
            }
        }
    }

    private val legacyListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            handleNewLocation(location)
        }
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    @SuppressLint("MissingPermission")
    fun startTracking() {
        synchronized(trackerLock) {
            if (isTracking) {
                checkAndRecoverIfStale()
                return
            }
            resetStationaryState()
            if (_locationState.value.point == null) {
                _locationState.value = _locationState.value.copy(status = LocationStatus.ACQUIRING)
            }

            registerLocationCallbacks()
        }
    }

    @SuppressLint("MissingPermission")
    private fun removeAllLocationListeners() {
        try {
            fusedClient.removeLocationUpdates(locationCallback)
        } catch (_: Exception) {}
        try {
            locationManager?.removeUpdates(legacyListener)
        } catch (_: Exception) {}
        _activeListenerCount.value = 0
    }

    @SuppressLint("MissingPermission")
    private fun registerLocationCallbacks() {
        // Ensure zero duplicate GPS listeners before binding the single shared listener
        removeAllLocationListeners()
        val intervalMs = if (isStationaryMode && !highFrequencyMode) STATIONARY_INTERVAL_MS else ACTIVE_INTERVAL_MS
        val minIntervalMs = if (isStationaryMode && !highFrequencyMode) STATIONARY_MIN_INTERVAL_MS else ACTIVE_MIN_INTERVAL_MS
        currentIntervalMs = intervalMs
        try {
            // Setup continuous high-accuracy fused location request with 0m min distance and 0ms max delay
            // so OEM stationary sleep / batching filters never delay or freeze chainage updates.
            val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, intervalMs)
                .setMinUpdateIntervalMillis(minIntervalMs)
                .setMinUpdateDistanceMeters(0f)
                .setMaxUpdateDelayMillis(0L)
                .setWaitForAccurateLocation(false)
                .build()

            fusedClient.requestLocationUpdates(request, locationCallback, Looper.getMainLooper())
                .addOnFailureListener {
                    synchronized(trackerLock) {
                        if (isTracking) {
                            removeAllLocationListeners()
                            startLegacyFallback(intervalMs)
                        }
                    }
                }

            fusedClient.lastLocation.addOnSuccessListener { loc ->
                if (loc != null && _locationState.value.point == null) {
                    handleNewLocation(
                        loc = loc,
                        maxAgeMs = MAX_ACCEPTABLE_LAST_LOCATION_AGE_MS,
                        maxAccuracyForCachedFallback = MAX_LAST_LOCATION_FALLBACK_ACCURACY_M
                    )
                }
            }

            isTracking = true
            _activeListenerCount.value = 1
            _isTrackingFlow.value = true
            try {
                com.example.analytics.LocalUsageAnalyticsStore.getInstance(appContext)
                    .onGpsTrackingStateChanged(true)
            } catch (_: Throwable) {}
            if (lastCallbackMillis.get() == 0L) {
                lastCallbackMillis.set(System.currentTimeMillis())
            }
        } catch (e: SecurityException) {
            isTracking = false
            _activeListenerCount.value = 0
            _isTrackingFlow.value = false
            _locationState.value = _locationState.value.copy(status = LocationStatus.PERMISSION_DENIED)
        } catch (e: Exception) {
            startLegacyFallback(intervalMs)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLegacyFallback(intervalMs: Long = ACTIVE_INTERVAL_MS) {
        try {
            val provider = if (locationManager?.isProviderEnabled(LocationManager.GPS_PROVIDER) == true) {
                LocationManager.GPS_PROVIDER
            } else {
                LocationManager.NETWORK_PROVIDER
            }
            locationManager?.requestLocationUpdates(
                provider,
                intervalMs,
                0f,
                legacyListener,
                Looper.getMainLooper()
            )
            isTracking = true
            _activeListenerCount.value = 1
            _isTrackingFlow.value = true
            try {
                com.example.analytics.LocalUsageAnalyticsStore.getInstance(appContext)
                    .onGpsTrackingStateChanged(true)
            } catch (_: Throwable) {}
            if (lastCallbackMillis.get() == 0L) {
                lastCallbackMillis.set(System.currentTimeMillis())
            }
        } catch (e: Exception) {
            isTracking = false
            _activeListenerCount.value = 0
            _isTrackingFlow.value = false
            _locationState.value = _locationState.value.copy(status = LocationStatus.DISABLED)
        }
    }

    private fun resetStationaryState() {
        isStationaryMode = false
        currentIntervalMs = ACTIVE_INTERVAL_MS
        stationaryAnchorLat = null
        stationaryAnchorLng = null
        stationarySinceMs = 0L
    }

    private fun switchPollingInterval(stationary: Boolean) {
        val targetStationary = stationary && !highFrequencyMode
        val targetInterval = if (targetStationary) STATIONARY_INTERVAL_MS else ACTIVE_INTERVAL_MS
        if (isStationaryMode == targetStationary && currentIntervalMs == targetInterval) return
        isStationaryMode = targetStationary
        currentIntervalMs = targetInterval
        if (isTracking) {
            removeAllLocationListeners()
            registerLocationCallbacks()
        }
    }

    internal fun evaluateAdaptivePolling(lat: Double, lng: Double, speedMps: Float?, nowMs: Long) {
        if (highFrequencyMode) {
            if (isStationaryMode) switchPollingInterval(stationary = false)
            stationaryAnchorLat = lat
            stationaryAnchorLng = lng
            stationarySinceMs = nowMs
            return
        }

        val anchorLat = stationaryAnchorLat
        val anchorLng = stationaryAnchorLng
        val movedMetres = if (anchorLat != null && anchorLng != null) {
            com.example.geo.GeoUtils.distanceMetres(GeoPoint(anchorLat, anchorLng), GeoPoint(lat, lng))
        } else {
            Double.MAX_VALUE
        }

        val isMovingFast = (speedMps != null && speedMps >= MOVEMENT_WAKE_SPEED_MPS) ||
            (anchorLat != null && movedMetres >= STATIONARY_DISPLACEMENT_METRES)

        if (anchorLat == null || isMovingFast) {
            stationaryAnchorLat = lat
            stationaryAnchorLng = lng
            stationarySinceMs = nowMs
            if (isStationaryMode) {
                switchPollingInterval(stationary = false)
            }
            return
        }

        val isSlow = speedMps == null || speedMps < STATIONARY_SPEED_THRESHOLD_MPS
        if (isSlow && movedMetres < STATIONARY_DISPLACEMENT_METRES) {
            if (stationarySinceMs <= 0L) {
                stationarySinceMs = nowMs
            } else if (!isStationaryMode && (nowMs - stationarySinceMs) >= STATIONARY_DWELL_MS) {
                switchPollingInterval(stationary = true)
            }
        } else {
            stationaryAnchorLat = lat
            stationaryAnchorLng = lng
            stationarySinceMs = nowMs
        }
    }

    /**
     * Automatic watchdog check: if tracking is active and no location callback has arrived
     * within the stall threshold (e.g. after provider transition or temporary GPS drop),
     * automatically re-requests an immediate fix and re-binds the listener without app restart.
     */
    @SuppressLint("MissingPermission")
    fun checkAndRecoverIfStale(stallThresholdMs: Long = 8_000L): Boolean {
        if (!isTracking) return false
        val effectiveThreshold = maxOf(stallThresholdMs, currentIntervalMs * 2L + 4_000L)
        val lastMs = lastCallbackMillis.get()
        val now = System.currentTimeMillis()
        val curState = _locationState.value
        val fixExpired = curState.lastFixTime > 0L && (now - curState.lastFixTime) > DEFAULT_GPS_FRESH_AGE_MS
        if (fixExpired && (curState.status == LocationStatus.READY || curState.status == LocationStatus.POOR_ACCURACY)) {
            _locationState.value = curState.copy(status = LocationStatus.STALE)
        }
        if (lastMs > 0L && (now - lastMs) > effectiveThreshold) {
            stallRecoveries.incrementAndGet()
            lastCallbackMillis.set(now)
            resetStationaryState()
            removeAllLocationListeners()
            registerLocationCallbacks()
            forceRefreshLocation()
            return true
        }
        return false
    }

    fun stopTracking() {
        synchronized(trackerLock) {
            if (!isTracking) return
            removeAllLocationListeners()
            isTracking = false
            _isTrackingFlow.value = false
            resetStationaryState()
            _locationState.value = _locationState.value.copy(status = LocationStatus.IDLE)
            try {
                com.example.analytics.LocalUsageAnalyticsStore.getInstance(appContext)
                    .onGpsTrackingStateChanged(false)
            } catch (_: Throwable) {}
        }
    }

    internal fun handleNewLocation(
        loc: Location,
        maxAgeMs: Long = MAX_LIVE_LOCATION_AGE_MS,
        maxAccuracyForCachedFallback: Float? = null,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (!isValidCoordinate(loc.latitude, loc.longitude)) return false
        // Use true OS fix timestamp so stale cached lastLocation fixes are NEVER disguised as fresh
        val rawFixTime = loc.time
        if (maxAccuracyForCachedFallback != null && rawFixTime <= 0L) {
            return false
        }
        val effectiveFixTime = if (rawFixTime > 0L) rawFixTime.coerceAtMost(nowMs + 2_000L) else nowMs
        val fixAgeMs = (nowMs - effectiveFixTime).coerceAtLeast(0L)
        if (maxAgeMs > 0L && fixAgeMs > maxAgeMs) {
            return false
        }

        // Strict monotonic timestamp guard: older background/network callbacks must never overwrite newer fixes
        val previousLatestFix = latestAcceptedFixTimeMs.get()
        if (previousLatestFix > 0L && effectiveFixTime < previousLatestFix - 500L) {
            return false
        }

        val accuracy = if (loc.accuracy.isNaN() || loc.accuracy < 0f) 0f else loc.accuracy
        if (maxAccuracyForCachedFallback != null && accuracy > maxAccuracyForCachedFallback) {
            return false
        }

        latestAcceptedFixTimeMs.set(effectiveFixTime)
        lastCallbackMillis.set(nowMs)
        val status = if (accuracy <= 15.0f) LocationStatus.READY else LocationStatus.POOR_ACCURACY
        val point = GeoPoint(loc.latitude, loc.longitude, loc.altitude)
        val validBearing = if (loc.hasBearing() && !loc.bearing.isNaN()) loc.bearing else null
        val validSpeed = if (loc.hasSpeed() && !loc.speed.isNaN() && loc.speed >= 0f) loc.speed else null

        evaluateAdaptivePolling(loc.latitude, loc.longitude, validSpeed, nowMs)

        try {
            com.example.analytics.LocalUsageAnalyticsStore.getInstance(appContext)
                .onValidGpsFix(point, accuracy, effectiveFixTime)
        } catch (_: Throwable) {}

        _locationState.value = LocationState(
            point = point,
            accuracy = accuracy,
            bearing = validBearing,
            speed = validSpeed,
            altitude = loc.altitude,
            status = status,
            lastFixTime = effectiveFixTime
        )
        return true
    }

    /**
     * Forces an immediate high-accuracy GPS fix update.
     */
    @SuppressLint("MissingPermission")
    fun forceRefreshLocation(onComplete: ((Boolean) -> Unit)? = null) {
        if (isStationaryMode) {
            switchPollingInterval(stationary = false)
        }
        try {
            val cts = CancellationTokenSource()
            fusedClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token)
                .addOnSuccessListener { loc ->
                    if (loc != null && handleNewLocation(loc, maxAgeMs = DEFAULT_GPS_FRESH_AGE_MS)) {
                        onComplete?.invoke(true)
                    } else {
                        fusedClient.lastLocation.addOnSuccessListener { lastLoc ->
                            val accepted = lastLoc != null && handleNewLocation(
                                loc = lastLoc,
                                maxAgeMs = DEFAULT_GPS_FRESH_AGE_MS,
                                maxAccuracyForCachedFallback = MAX_LAST_LOCATION_FALLBACK_ACCURACY_M
                            )
                            onComplete?.invoke(accepted)
                        }.addOnFailureListener {
                            onComplete?.invoke(false)
                        }
                    }
                }
                .addOnFailureListener {
                    onComplete?.invoke(false)
                }
        } catch (e: Exception) {
            onComplete?.invoke(false)
        }
    }

    /**
     * Coroutine-friendly GPS refresh with bounded timeout and stale-listener recovery.
     * Returns true if a valid fresh fix was obtained or confirmed, false otherwise.
     * Never fabricates GPS coordinates on failure or timeout.
     */
    @SuppressLint("MissingPermission")
    suspend fun refreshGpsAsync(
        forceNewFix: Boolean = true,
        timeoutMs: Long = 3_500L,
        maxFreshAgeMs: Long = DEFAULT_GPS_FRESH_AGE_MS
    ): Boolean {
        val currentValidation = validateLocationState(maxFreshAgeMs = maxFreshAgeMs)
        if (!forceNewFix && currentValidation.isValid && currentValidation.isFresh) {
            return true
        }

        if (isStationaryMode) {
            switchPollingInterval(stationary = false)
        }

        // If tracking is active and listener looks stale, rebind cleanly without creating duplicate listeners
        if (isTracking) {
            val lastCb = lastCallbackMillis.get()
            if (lastCb > 0L && (System.currentTimeMillis() - lastCb) > maxFreshAgeMs) {
                removeAllLocationListeners()
                registerLocationCallbacks()
            }
        }

        val freshFixObtained = withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<Boolean> { cont: CancellableContinuation<Boolean> ->
                val cts = CancellationTokenSource()
                cont.invokeOnCancellation {
                    try { cts.cancel() } catch (_: Exception) {}
                }
                try {
                    fusedClient.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token)
                        .addOnSuccessListener { loc ->
                            if (loc != null && handleNewLocation(loc, maxAgeMs = maxFreshAgeMs)) {
                                if (cont.isActive) cont.resume(true)
                            } else {
                                fusedClient.lastLocation.addOnSuccessListener { lastLoc ->
                                    val accepted = lastLoc != null && handleNewLocation(
                                        loc = lastLoc,
                                        maxAgeMs = maxFreshAgeMs,
                                        maxAccuracyForCachedFallback = MAX_LAST_LOCATION_FALLBACK_ACCURACY_M
                                    )
                                    if (cont.isActive) cont.resume(accepted)
                                }.addOnFailureListener {
                                    if (cont.isActive) cont.resume(false)
                                }
                            }
                        }
                        .addOnFailureListener {
                            if (cont.isActive) cont.resume(false)
                        }
                } catch (_: Exception) {
                    if (cont.isActive) cont.resume(false)
                }
            }
        }

        if (freshFixObtained == true) return true

        // If getCurrentLocation timed out (e.g. unit tests or indoor sensor), accept existing valid fresh fix if available
        val postValidation = validateLocationState(maxFreshAgeMs = maxFreshAgeMs)
        return postValidation.isValid && postValidation.isFresh
    }

    /**
     * Injects synthetic location (used for testing or emulator field simulation).
     */
    fun injectLocation(
        lat: Double,
        lng: Double,
        accuracy: Float = 2.5f,
        altitude: Double = 270.0,
        bearing: Float? = null,
        speed: Float? = null,
        fixTimeMs: Long = System.currentTimeMillis()
    ) {
        val now = if (fixTimeMs > 0L) fixTimeMs else System.currentTimeMillis()
        lastCallbackMillis.set(now)
        latestAcceptedFixTimeMs.set(now)
        val point = GeoPoint(lat, lng, altitude)
        val status = if (accuracy <= 15.0f) LocationStatus.READY else LocationStatus.POOR_ACCURACY
        _locationState.value = LocationState(
            point = point,
            accuracy = accuracy,
            bearing = bearing,
            speed = speed,
            altitude = altitude,
            status = status,
            lastFixTime = now
        )
    }
}
