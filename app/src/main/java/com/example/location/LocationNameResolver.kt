package com.example.location

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import android.util.Log
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Intelligent Reverse Geocoding and Location Name Engine for CTECS.
 * Automatically resolves GPS coordinates into concise, meaningful location names
 * (e.g. "Dehradun, Uttarakhand" or "Rehmadpur, Roorkee"), avoiding long postal addresses.
 * Features bounded LRU spatial caching, in-flight deduplication, and offline failure backoff
 * to prevent unnecessary network, data, and battery consumption.
 */
object LocationNameResolver {

    private const val TAG = "LocationNameResolver"
    private const val MAX_CACHE_ENTRIES = 256
    const val FAILURE_BACKOFF_MS = 30_000L

    // Bounded LRU cache keyed by ~100m coordinate grid cells ("lat*1000:lng*1000")
    private val locationCache = LruCache<String, String>(MAX_CACHE_ENTRIES)
    private val inFlightCells = ConcurrentHashMap.newKeySet<String>()
    private val failureBackoffUntilMs = AtomicLong(0L)
    private val nextRequestSeq = AtomicLong(0L)
    private val latestCommittedSeq = AtomicLong(0L)

    const val MIN_MOVEMENT_METRES = 120.0
    const val MIN_LOOKUP_DEBOUNCE_MS = 5_000L
    const val BLANK_RETRY_DEBOUNCE_MS = 10_000L

    @Volatile
    private var lastResolvedLat: Double? = null
    @Volatile
    private var lastResolvedLng: Double? = null
    @Volatile
    private var lastResolvedName: String = ""
    @Volatile
    private var lastResolveTimeMs: Long = 0L

    fun isValidCoordinate(latitude: Double, longitude: Double): Boolean {
        if (!latitude.isFinite() || !longitude.isFinite()) return false
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return false
        if (latitude == 0.0 && longitude == 0.0) return false
        return true
    }

    fun getLastResolvedName(): String = lastResolvedName

    /**
     * Evaluates whether a new reverse-geocoding lookup should be triggered for a valid GPS fix.
     * Avoids redundant stationary polling while updating cleanly when the user moves >= 120 m
     * or when no valid location name has been resolved yet.
     */
    fun shouldTriggerLookup(
        latitude: Double,
        longitude: Double,
        isGpsValidAndFresh: Boolean,
        lastGeocodedLat: Double?,
        lastGeocodedLng: Double?,
        lastAttemptTimeMs: Long,
        currentLocationName: String,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (!isGpsValidAndFresh || !isValidCoordinate(latitude, longitude)) return false

        val elapsedMs = (nowMs - lastAttemptTimeMs).coerceAtLeast(0L)
        if (currentLocationName.isBlank()) {
            return lastAttemptTimeMs == 0L || elapsedMs >= BLANK_RETRY_DEBOUNCE_MS
        }

        if (lastGeocodedLat == null || lastGeocodedLng == null) {
            return elapsedMs >= MIN_LOOKUP_DEBOUNCE_MS
        }

        val movedMetres = calculateDistanceMeters(latitude, longitude, lastGeocodedLat, lastGeocodedLng)
        return movedMetres >= MIN_MOVEMENT_METRES && elapsedMs >= MIN_LOOKUP_DEBOUNCE_MS
    }

    internal fun cellKeyFor(latitude: Double, longitude: Double): String {
        return "${(latitude * 1000).toLong()}:${(longitude * 1000).toLong()}"
    }

    internal fun cacheSize(): Int = locationCache.size()

    internal fun putCachedLocationForTest(latitude: Double, longitude: Double, name: String) {
        locationCache.put(cellKeyFor(latitude, longitude), name)
    }

    internal fun isInFailureBackoff(nowMs: Long = System.currentTimeMillis()): Boolean {
        return nowMs < failureBackoffUntilMs.get()
    }

    internal fun recordFailureBackoff(nowMs: Long = System.currentTimeMillis()) {
        failureBackoffUntilMs.set(nowMs + FAILURE_BACKOFF_MS)
    }

    /**
     * Allocates a monotonic sequence token so callers can guarantee older slow geocoding
     * responses never overwrite a newer location result.
     */
    internal fun allocateRequestSequence(): Long = nextRequestSeq.incrementAndGet()

    /**
     * Commits a resolved location name only if [requestSeq] is not older than the latest
     * already-committed resolution. Returns the authoritative latest location name.
     */
    @Synchronized
    internal fun commitResolvedLocationIfLatest(
        requestSeq: Long,
        latitude: Double,
        longitude: Double,
        resolvedName: String,
        nowMs: Long = System.currentTimeMillis()
    ): String {
        if (resolvedName.isBlank()) return lastResolvedName
        val cellKey = cellKeyFor(latitude, longitude)
        locationCache.put(cellKey, resolvedName)
        if (requestSeq >= latestCommittedSeq.get()) {
            latestCommittedSeq.set(requestSeq)
            lastResolvedLat = latitude
            lastResolvedLng = longitude
            lastResolvedName = resolvedName
            lastResolveTimeMs = nowMs
            failureBackoffUntilMs.set(0L)
            return resolvedName
        }
        return lastResolvedName
    }

    /**
     * Resolves the current location name from GPS coordinates.
     * Checks in-memory cache first, then performs intelligent reverse geocoding on IO dispatcher.
     * Retains the last valid location name on invalid coordinates, temporary GPS loss, or offline errors,
     * and prevents older slow responses from overwriting newer location results.
     */
    suspend fun resolveLocationName(
        context: Context,
        latitude: Double,
        longitude: Double
    ): String = withContext(Dispatchers.IO) {
        if (!isValidCoordinate(latitude, longitude)) return@withContext lastResolvedName

        val requestSeq = allocateRequestSequence()

        // 1. Spatial cache check: if moved less than 100m from last resolution, reuse immediately
        val lastLat = lastResolvedLat
        val lastLng = lastResolvedLng
        if (lastLat != null && lastLng != null && lastResolvedName.isNotBlank()) {
            val dist = calculateDistanceMeters(latitude, longitude, lastLat, lastLng)
            if (dist < 100.0) {
                return@withContext lastResolvedName
            }
        }

        // 2. Bounded grid cell cache check (~100m cell)
        val cellKey = cellKeyFor(latitude, longitude)
        val cached = locationCache.get(cellKey)
        if (!cached.isNullOrBlank()) {
            return@withContext commitResolvedLocationIfLatest(
                requestSeq = requestSeq,
                latitude = latitude,
                longitude = longitude,
                resolvedName = cached
            )
        }

        // 3. Offline / failure backoff guard to avoid repeated 4s Geocoder blocks when offline
        val nowMs = System.currentTimeMillis()
        if (isInFailureBackoff(nowMs)) {
            return@withContext lastResolvedName
        }

        // 4. Geocode with Geocoder (deduplicated per grid cell)
        if (!Geocoder.isPresent()) {
            return@withContext lastResolvedName
        }
        if (!inFlightCells.add(cellKey)) {
            return@withContext lastResolvedName
        }

        val appContext = context.applicationContext
        val resolved = try {
            withTimeoutOrNull(4000L) {
                val geocoder = Geocoder(appContext, Locale.getDefault())
                val addresses: List<Address>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    try {
                        @Suppress("DEPRECATION")
                        geocoder.getFromLocation(latitude, longitude, 1)
                    } catch (e: Exception) {
                        null
                    }
                } else {
                    @Suppress("DEPRECATION")
                    geocoder.getFromLocation(latitude, longitude, 1)
                }

                val address = addresses?.firstOrNull()
                if (address != null) {
                    formatShortLocationName(address)
                } else {
                    null
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Reverse geocode failed: ${e.message}")
            null
        } finally {
            inFlightCells.remove(cellKey)
        }

        if (!resolved.isNullOrBlank()) {
            return@withContext commitResolvedLocationIfLatest(
                requestSeq = requestSeq,
                latitude = latitude,
                longitude = longitude,
                resolvedName = resolved
            )
        }

        recordFailureBackoff()
        // Return last valid cached result or empty string (never return 'None')
        return@withContext lastResolvedName
    }

    /**
     * Extracts a clean, short, meaningful location name from Address.
     * Prefers Village/Locality + City/District (e.g. "Chhapar, Muzaffarnagar" or "Rehmadpur, Roorkee")
     * or City + State (e.g. "Roorkee, Uttarakhand"), omitting lengthy street/postal numbers.
     */
    fun formatShortLocationName(address: Address): String {
        val subLocality = address.subLocality?.trim()?.takeIf { isValidName(it) }
        val locality = address.locality?.trim()?.takeIf { isValidName(it) }
        val subAdmin = address.subAdminArea?.trim()?.takeIf { isValidName(it) }
        val admin = address.adminArea?.trim()?.takeIf { isValidName(it) }
        val country = address.countryName?.trim()?.takeIf { isValidName(it) }

        // Clean out words like "District" or "Division" to keep text compact
        val cleanSubAdmin = subAdmin?.replace(Regex("(?i)\\s*(District|Division|Tehsil)"), "")?.trim()
            ?.takeIf { isValidName(it) }
        val cleanAdmin = admin?.replace(Regex("(?i)\\s*(State|Province)"), "")?.trim()
            ?.takeIf { isValidName(it) }

        return when {
            // Case 1: SubLocality (Area/Village) + Locality (City/Town) e.g. "Rehmadpur, Roorkee"
            !subLocality.isNullOrBlank() && !locality.isNullOrBlank() && !subLocality.equals(locality, ignoreCase = true) -> {
                "$subLocality, $locality"
            }
            // Case 2: SubLocality (Village/Area) + District e.g. "Barla, Muzaffarnagar"
            !subLocality.isNullOrBlank() && !cleanSubAdmin.isNullOrBlank() && !subLocality.equals(cleanSubAdmin, ignoreCase = true) -> {
                "$subLocality, $cleanSubAdmin"
            }
            // Case 3: Locality (Town/Village) + District e.g. "Chhapar, Muzaffarnagar"
            !locality.isNullOrBlank() && !cleanSubAdmin.isNullOrBlank() && !locality.equals(cleanSubAdmin, ignoreCase = true) -> {
                "$locality, $cleanSubAdmin"
            }
            // Case 4: Locality (City) + State e.g. "Roorkee, Uttarakhand", "Haridwar, Uttarakhand"
            !locality.isNullOrBlank() && !cleanAdmin.isNullOrBlank() && !locality.equals(cleanAdmin, ignoreCase = true) -> {
                "$locality, $cleanAdmin"
            }
            // Case 5: SubLocality + State e.g. "Doiwala, Uttarakhand"
            !subLocality.isNullOrBlank() && !cleanAdmin.isNullOrBlank() && !subLocality.equals(cleanAdmin, ignoreCase = true) -> {
                "$subLocality, $cleanAdmin"
            }
            // Case 6: District + State
            !cleanSubAdmin.isNullOrBlank() && !cleanAdmin.isNullOrBlank() && !cleanSubAdmin.equals(cleanAdmin, ignoreCase = true) -> {
                "$cleanSubAdmin, $cleanAdmin"
            }
            // Case 7: Locality alone
            !locality.isNullOrBlank() -> locality
            // Case 8: SubLocality alone
            !subLocality.isNullOrBlank() -> subLocality
            // Case 9: District alone
            !cleanSubAdmin.isNullOrBlank() -> cleanSubAdmin
            // Case 10: State + Country
            !cleanAdmin.isNullOrBlank() && !country.isNullOrBlank() -> "$cleanAdmin, $country"
            !cleanAdmin.isNullOrBlank() -> cleanAdmin
            !country.isNullOrBlank() -> country
            else -> ""
        }
    }

    private fun isValidName(name: String): Boolean {
        if (name.isBlank()) return false
        val lower = name.lowercase(Locale.ROOT)
        return lower != "null" && lower != "none" && lower != "unnamed road" && !name.all { it.isDigit() || it == '-' || it == '+' }
    }

    @Synchronized
    fun invalidateCache() {
        locationCache.evictAll()
        lastResolvedLat = null
        lastResolvedLng = null
        lastResolvedName = ""
        lastResolveTimeMs = 0L
        failureBackoffUntilMs.set(0L)
        nextRequestSeq.set(0L)
        latestCommittedSeq.set(0L)
    }

    internal fun calculateDistanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371000.0 // Earth radius in meters
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
                sin(dLon / 2) * sin(dLon / 2)
        val c = 2 * atan2(sqrt(a), sqrt(1 - a))
        return r * c
    }
}
