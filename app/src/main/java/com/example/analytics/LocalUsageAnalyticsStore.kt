package com.example.analytics

import android.content.Context
import android.content.SharedPreferences
import com.example.geo.GeoUtils
import com.example.model.GeoPoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Local-only, privacy-first CTECS Usage Analytics engine.
 *
 * Architecture & Privacy Guarantees:
 * - Stored 100% locally in a dedicated `SharedPreferences` file (`ctecs_local_usage_analytics_v1`),
 *   completely isolated from project records, photos, videos, GPS calibrations, KMZ/KML files,
 *   surveys, DPR documents, weather reports, and app settings.
 * - Never uploads analytics to any cloud service.
 * - Never requests Android Usage Access (`PACKAGE_USAGE_STATS`) or tracks other apps.
 * - Never reads photo/video/document contents, passwords, or sensitive input.
 * - Zero background polling timers: purely event-driven with batched disk writes and cached
 *   summary snapshots calculated on demand.
 */
class LocalUsageAnalyticsStore(
    context: Context,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    private val lock = Any()

    private val _collectionEnabled = MutableStateFlow(prefs.getBoolean(KEY_COLLECTION_ENABLED, true))
    val collectionEnabled: StateFlow<Boolean> = _collectionEnabled.asStateFlow()

    private val _dataRevision = MutableStateFlow(0L)
    val dataRevision: StateFlow<Long> = _dataRevision.asStateFlow()

    // In-memory state loaded lazily and persisted in batched writes
    private val dailyBuckets = LinkedHashMap<String, DailyUsageBucket>()
    private val sessions = ArrayList<UsageSessionRecord>()
    private val snapshotCache = ConcurrentHashMap<UsageDateRange, Pair<Long, UsageDashboardSnapshot>>()

    // Active runtime trackers (event-driven, zero polling timers)
    private var activeSessionStartMs: Long? = null
    private var activeSessionId: String? = null
    private var activeSessionFeatureDurations = HashMap<String, Long>()
    private var currentFeature: CtecsFeatureModule? = null
    private var currentFeatureStartMs: Long? = null

    private var gpsTrackingStartMs: Long? = null
    private var lastValidGpsPoint: GeoPoint? = null
    private var lastValidGpsTimeMs: Long = 0L

    private var lastFlushMs: Long = 0L
    private var dirty: Boolean = false

    init {
        loadFromDiskLocked()
    }

    fun setCollectionEnabled(enabled: Boolean) {
        synchronized(lock) {
            val now = clockMs()
            if (!enabled) {
                finalizeActiveFeatureLocked(now)
                finalizeActiveSessionLocked(now)
                finalizeGpsTrackingLocked(now)
                flushToDiskLocked(force = true, nowMs = now)
            }
            _collectionEnabled.value = enabled
            prefs.edit().putBoolean(KEY_COLLECTION_ENABLED, enabled).apply()
        }
    }

    fun onAppForegrounded(initialFeature: CtecsFeatureModule = CtecsFeatureModule.HOME) {
        synchronized(lock) {
            if (!_collectionEnabled.value) return
            val now = clockMs()
            if (activeSessionStartMs == null) {
                activeSessionStartMs = now
                activeSessionId = UUID.randomUUID().toString().take(12)
                activeSessionFeatureDurations.clear()
                val bucket = getOrCreateBucketLocked(now)
                dailyBuckets[bucket.dateKey] = bucket.copy(sessionCount = bucket.sessionCount + 1)
                dirty = true
            }
            if (currentFeature == null) {
                enterFeatureLocked(initialFeature, now, countVisit = true)
            }
            bumpRevisionLocked()
            flushToDiskLocked(force = false, nowMs = now)
        }
    }

    fun onAppBackgrounded() {
        synchronized(lock) {
            val now = clockMs()
            finalizeActiveFeatureLocked(now)
            finalizeActiveSessionLocked(now)
            flushToDiskLocked(force = true, nowMs = now)
            bumpRevisionLocked()
        }
    }

    fun onFeatureEntered(module: CtecsFeatureModule) {
        synchronized(lock) {
            if (!_collectionEnabled.value) return
            val now = clockMs()
            if (activeSessionStartMs == null) {
                activeSessionStartMs = now
                activeSessionId = UUID.randomUUID().toString().take(12)
                activeSessionFeatureDurations.clear()
                val bucket = getOrCreateBucketLocked(now)
                dailyBuckets[bucket.dateKey] = bucket.copy(sessionCount = bucket.sessionCount + 1)
            }
            if (currentFeature == module && currentFeatureStartMs != null) {
                return
            }
            finalizeActiveFeatureLocked(now)
            enterFeatureLocked(module, now, countVisit = true)
            bumpRevisionLocked()
            flushToDiskLocked(force = false, nowMs = now)
        }
    }

    fun onGpsTrackingStateChanged(active: Boolean) {
        synchronized(lock) {
            val now = clockMs()
            if (active) {
                if (!_collectionEnabled.value) return
                if (gpsTrackingStartMs == null) {
                    gpsTrackingStartMs = now
                    lastValidGpsPoint = null
                    lastValidGpsTimeMs = 0L
                    val bucket = getOrCreateBucketLocked(now)
                    dailyBuckets[bucket.dateKey] = bucket.copy(
                        gpsTrackingSessions = bucket.gpsTrackingSessions + 1
                    )
                    dirty = true
                    bumpRevisionLocked()
                }
            } else {
                finalizeGpsTrackingLocked(now)
                flushToDiskLocked(force = false, nowMs = now)
                bumpRevisionLocked()
            }
        }
    }

    /**
     * Accumulates reliable travelled distance only from valid high-accuracy GPS fixes.
     * Rejects noisy fixes (>25m accuracy), sub-meter jitter (<1.0m), or impossible jumps (>150 m/s).
     */
    fun onValidGpsFix(point: GeoPoint, accuracyMetres: Float, fixTimeMs: Long) {
        synchronized(lock) {
            if (!_collectionEnabled.value || gpsTrackingStartMs == null) return
            if (accuracyMetres <= 0f || accuracyMetres > MAX_RELIABLE_DISTANCE_ACCURACY_M) return
            val prev = lastValidGpsPoint
            val prevTime = lastValidGpsTimeMs
            lastValidGpsPoint = point
            lastValidGpsTimeMs = fixTimeMs
            if (prev == null || prevTime <= 0L) return

            val dtSec = ((fixTimeMs - prevTime).coerceAtLeast(100L)) / 1000.0
            val distM = GeoUtils.distanceMetres(prev, point)
            if (distM.isNaN() || distM.isInfinite()) return
            if (distM < MIN_RELIABLE_STEP_METRES) return
            val speedMps = distM / dtSec
            if (speedMps > MAX_RELIABLE_SPEED_MPS) return

            val bucket = getOrCreateBucketLocked(clockMs())
            dailyBuckets[bucket.dateKey] = bucket.copy(
                distanceTravelledMetres = bucket.distanceTravelledMetres + distM,
                hasReliableDistance = true
            )
            dirty = true
        }
    }

    fun recordSurveyDuration(durationMs: Long) {
        if (durationMs <= 0L) return
        synchronized(lock) {
            if (!_collectionEnabled.value) return
            val now = clockMs()
            val bucket = getOrCreateBucketLocked(now)
            dailyBuckets[bucket.dateKey] = bucket.copy(
                surveyDurationMs = bucket.surveyDurationMs + durationMs
            )
            dirty = true
            bumpRevisionLocked()
            flushToDiskLocked(force = true, nowMs = now)
        }
    }

    fun recordCameraCapture() {
        synchronized(lock) {
            if (!_collectionEnabled.value) return
            val now = clockMs()
            val bucket = getOrCreateBucketLocked(now)
            dailyBuckets[bucket.dateKey] = bucket.copy(
                cameraCaptureCount = bucket.cameraCaptureCount + 1
            )
            dirty = true
            bumpRevisionLocked()
            flushToDiskLocked(force = false, nowMs = now)
        }
    }

    fun recordVideoRecording(durationMs: Long) {
        if (durationMs <= 0L) return
        synchronized(lock) {
            if (!_collectionEnabled.value) return
            val now = clockMs()
            val bucket = getOrCreateBucketLocked(now)
            dailyBuckets[bucket.dateKey] = bucket.copy(
                videoRecordingDurationMs = bucket.videoRecordingDurationMs + durationMs
            )
            dirty = true
            bumpRevisionLocked()
            flushToDiskLocked(force = true, nowMs = now)
        }
    }

    fun recordWeatherReportGenerated() {
        synchronized(lock) {
            if (!_collectionEnabled.value) return
            val now = clockMs()
            val bucket = getOrCreateBucketLocked(now)
            dailyBuckets[bucket.dateKey] = bucket.copy(
                weatherReportCount = bucket.weatherReportCount + 1
            )
            dirty = true
            bumpRevisionLocked()
            flushToDiskLocked(force = true, nowMs = now)
        }
    }

    fun recordScreenshotOrPdfExport() {
        synchronized(lock) {
            if (!_collectionEnabled.value) return
            val now = clockMs()
            val bucket = getOrCreateBucketLocked(now)
            dailyBuckets[bucket.dateKey] = bucket.copy(
                screenshotPdfExportCount = bucket.screenshotPdfExportCount + 1
            )
            dirty = true
            bumpRevisionLocked()
            flushToDiskLocked(force = true, nowMs = now)
        }
    }

    /**
     * Flushes any in-progress durations cleanly (without closing active session) so the
     * Usage Statistics dashboard always reflects up-to-the-second real recorded metrics.
     */
    fun checkpointActiveDurations() {
        synchronized(lock) {
            if (!_collectionEnabled.value) return
            val now = clockMs()
            currentFeature?.let { feature ->
                val start = currentFeatureStartMs
                if (start != null && now > start) {
                    val delta = (now - start).coerceAtMost(MAX_SINGLE_SPAN_MS)
                    addFeatureDurationLocked(feature, delta, now)
                    currentFeatureStartMs = now
                }
            }
            val gpsStart = gpsTrackingStartMs
            if (gpsStart != null && now > gpsStart) {
                val gpsDelta = (now - gpsStart).coerceAtMost(MAX_SINGLE_SPAN_MS)
                val bucket = getOrCreateBucketLocked(now)
                dailyBuckets[bucket.dateKey] = bucket.copy(
                    gpsTrackingDurationMs = bucket.gpsTrackingDurationMs + gpsDelta
                )
                gpsTrackingStartMs = now
                dirty = true
            }
            flushToDiskLocked(force = true, nowMs = now)
            bumpRevisionLocked()
        }
    }

    /**
     * Clears ONLY local usage analytics history.
     * Guaranteed NEVER to touch project data, photos, videos, GPS calibrations, KMZ/KML files,
     * survey records, DPR documents, weather reports, or application settings.
     */
    fun clearUsageHistory() {
        synchronized(lock) {
            dailyBuckets.clear()
            sessions.clear()
            snapshotCache.clear()
            activeSessionStartMs = null
            activeSessionId = null
            activeSessionFeatureDurations.clear()
            currentFeature = null
            currentFeatureStartMs = null
            gpsTrackingStartMs = null
            lastValidGpsPoint = null
            lastValidGpsTimeMs = 0L
            dirty = false
            prefs.edit()
                .remove(KEY_BUCKETS_JSON)
                .remove(KEY_SESSIONS_JSON)
                .apply()
            bumpRevisionLocked()
        }
    }

    /**
     * Computes or returns cached [UsageDashboardSnapshot] for [dateRange].
     * Only recalculates when underlying revision changes or [forceRefresh] is requested.
     */
    fun getDashboardSnapshot(
        dateRange: UsageDateRange,
        forceRefresh: Boolean = false
    ): UsageDashboardSnapshot {
        if (forceRefresh) {
            checkpointActiveDurations()
        }
        val currentRev = _dataRevision.value
        if (!forceRefresh) {
            val cached = snapshotCache[dateRange]
            if (cached != null && cached.first == currentRev) {
                return cached.second
            }
        }
        val snapshot = synchronized(lock) {
            buildSnapshotLocked(dateRange, clockMs())
        }
        snapshotCache[dateRange] = currentRev to snapshot
        return snapshot
    }

    /**
     * Deterministic helper for unit tests to record realistic historical daily buckets cleanly.
     */
    internal fun seedBucketForTesting(bucket: DailyUsageBucket, sessionRecords: List<UsageSessionRecord> = emptyList()) {
        synchronized(lock) {
            dailyBuckets[bucket.dateKey] = bucket
            sessions.addAll(sessionRecords)
            dirty = true
            flushToDiskLocked(force = true, nowMs = clockMs())
            bumpRevisionLocked()
        }
    }

    private fun enterFeatureLocked(module: CtecsFeatureModule, nowMs: Long, countVisit: Boolean) {
        currentFeature = module
        currentFeatureStartMs = nowMs
        val bucket = getOrCreateBucketLocked(nowMs)
        val visits = bucket.featureVisits.toMutableMap()
        if (countVisit) {
            visits[module.id] = (visits[module.id] ?: 0) + 1
        }
        val lastAccess = bucket.featureLastAccessMs.toMutableMap()
        lastAccess[module.id] = nowMs
        dailyBuckets[bucket.dateKey] = bucket.copy(
            featureVisits = visits,
            featureLastAccessMs = lastAccess
        )
        dirty = true
    }

    private fun finalizeActiveFeatureLocked(nowMs: Long) {
        val feature = currentFeature ?: return
        val start = currentFeatureStartMs
        currentFeature = null
        currentFeatureStartMs = null
        if (start != null && nowMs > start) {
            val delta = (nowMs - start).coerceAtMost(MAX_SINGLE_SPAN_MS)
            addFeatureDurationLocked(feature, delta, nowMs)
        }
    }

    private fun addFeatureDurationLocked(feature: CtecsFeatureModule, durationMs: Long, nowMs: Long) {
        if (durationMs <= 0L) return
        val bucket = getOrCreateBucketLocked(nowMs)
        val durations = bucket.featureDurationsMs.toMutableMap()
        durations[feature.id] = (durations[feature.id] ?: 0L) + durationMs

        val lastAccess = bucket.featureLastAccessMs.toMutableMap()
        lastAccess[feature.id] = nowMs

        val hour = Calendar.getInstance().apply { timeInMillis = nowMs }.get(Calendar.HOUR_OF_DAY).coerceIn(0, 23)
        val hourly = bucket.hourlyDurationMs.toMutableList()
        while (hourly.size < 24) hourly.add(0L)
        hourly[hour] = hourly[hour] + durationMs

        dailyBuckets[bucket.dateKey] = bucket.copy(
            activeDurationMs = bucket.activeDurationMs + durationMs,
            screenOnDurationMs = bucket.screenOnDurationMs + durationMs,
            hourlyDurationMs = hourly,
            featureDurationsMs = durations,
            featureLastAccessMs = lastAccess
        )
        activeSessionFeatureDurations[feature.id] =
            (activeSessionFeatureDurations[feature.id] ?: 0L) + durationMs
        dirty = true
    }

    private fun finalizeActiveSessionLocked(nowMs: Long) {
        val start = activeSessionStartMs ?: return
        val sid = activeSessionId ?: UUID.randomUUID().toString().take(12)
        activeSessionStartMs = null
        activeSessionId = null
        val duration = (nowMs - start).coerceAtLeast(0L).coerceAtMost(MAX_SINGLE_SPAN_MS)
        if (duration >= MIN_RECORDED_SESSION_MS) {
            val primaryFeature = activeSessionFeatureDurations.maxByOrNull { it.value }?.key
                ?: CtecsFeatureModule.HOME.id
            sessions.add(
                0,
                UsageSessionRecord(
                    id = sid,
                    startMs = start,
                    endMs = nowMs,
                    durationMs = duration,
                    primaryFeatureId = primaryFeature,
                    screenOnMs = duration
                )
            )
            while (sessions.size > MAX_STORED_SESSIONS) {
                sessions.removeAt(sessions.lastIndex)
            }
            dirty = true
        }
        activeSessionFeatureDurations.clear()
    }

    private fun finalizeGpsTrackingLocked(nowMs: Long) {
        val start = gpsTrackingStartMs ?: return
        gpsTrackingStartMs = null
        lastValidGpsPoint = null
        lastValidGpsTimeMs = 0L
        if (nowMs > start) {
            val delta = (nowMs - start).coerceAtMost(MAX_SINGLE_SPAN_MS)
            val bucket = getOrCreateBucketLocked(nowMs)
            dailyBuckets[bucket.dateKey] = bucket.copy(
                gpsTrackingDurationMs = bucket.gpsTrackingDurationMs + delta
            )
            dirty = true
        }
    }

    private fun buildSnapshotLocked(dateRange: UsageDateRange, nowMs: Long): UsageDashboardSnapshot {
        val todayStart = startOfDayMs(nowMs)
        val rangeStartMs = when (dateRange) {
            UsageDateRange.TODAY -> todayStart
            UsageDateRange.SEVEN_DAYS -> todayStart - (6L * MILLIS_PER_DAY)
            UsageDateRange.THIRTY_DAYS -> todayStart - (29L * MILLIS_PER_DAY)
            UsageDateRange.ALL_TIME -> Long.MIN_VALUE
        }

        val matchingBuckets = dailyBuckets.values
            .filter { it.dayStartMs >= rangeStartMs && it.dayStartMs <= todayStart + MILLIS_PER_DAY }
            .sortedBy { it.dayStartMs }

        var totalAppUsageMs = 0L
        var totalSessionsFromBuckets = 0
        var totalGpsMs = 0L
        var totalGpsSessions = 0
        var totalDistanceM = 0.0
        var anyReliableDistance = false
        var totalSurveyMs = 0L
        var totalCameraCaptures = 0
        var totalVideoMs = 0L
        var totalWeatherReports = 0
        var totalExports = 0
        var totalScreenOnMs = 0L

        val hourlyTotals = LongArray(24)
        val featureDurationTotals = HashMap<String, Long>()
        val featureVisitTotals = HashMap<String, Int>()
        val featureLastAccess = HashMap<String, Long>()

        matchingBuckets.forEach { b ->
            totalAppUsageMs += b.activeDurationMs
            totalSessionsFromBuckets += b.sessionCount
            totalGpsMs += b.gpsTrackingDurationMs
            totalGpsSessions += b.gpsTrackingSessions
            if (b.hasReliableDistance && b.distanceTravelledMetres > 0.0) {
                totalDistanceM += b.distanceTravelledMetres
                anyReliableDistance = true
            }
            totalSurveyMs += b.surveyDurationMs
            totalCameraCaptures += b.cameraCaptureCount
            totalVideoMs += b.videoRecordingDurationMs
            totalWeatherReports += b.weatherReportCount
            totalExports += b.screenshotPdfExportCount
            totalScreenOnMs += b.screenOnDurationMs

            for (h in 0 until minOf(24, b.hourlyDurationMs.size)) {
                hourlyTotals[h] += b.hourlyDurationMs[h]
            }
            b.featureDurationsMs.forEach { (k, v) ->
                featureDurationTotals[k] = (featureDurationTotals[k] ?: 0L) + v
            }
            b.featureVisits.forEach { (k, v) ->
                featureVisitTotals[k] = (featureVisitTotals[k] ?: 0) + v
            }
            b.featureLastAccessMs.forEach { (k, v) ->
                val prev = featureLastAccess[k] ?: 0L
                if (v > prev) featureLastAccess[k] = v
            }
        }

        val totalFeatureDuration = featureDurationTotals.values.sum()
        val featureSummaries = CtecsFeatureModule.entries.map { mod ->
            val dur = featureDurationTotals[mod.id] ?: 0L
            val visits = featureVisitTotals[mod.id] ?: 0
            val pct = if (totalFeatureDuration > 0L) {
                (dur.toFloat() / totalFeatureDuration.toFloat()) * 100f
            } else 0f
            FeatureUsageSummary(
                module = mod,
                visits = visits,
                activeDurationMs = dur,
                percentage = pct,
                lastAccessedMs = featureLastAccess[mod.id]
            )
        }.sortedWith(
            compareByDescending<FeatureUsageSummary> { it.activeDurationMs }
                .thenByDescending { it.visits }
        )

        val mostUsed = featureSummaries.firstOrNull { it.activeDurationMs > 0L || it.visits > 0 }?.module
        val cameraUsageMs = featureDurationTotals[CtecsFeatureModule.CAMERA.id] ?: 0L

        val daysDenominator = when (dateRange) {
            UsageDateRange.TODAY -> 1
            UsageDateRange.SEVEN_DAYS -> 7
            UsageDateRange.THIRTY_DAYS -> 30
            UsageDateRange.ALL_TIME -> matchingBuckets.size.coerceAtLeast(1)
        }
        val avgDailyMs = if (totalAppUsageMs > 0L) totalAppUsageMs / daysDenominator else null

        // Build daily trend points cleanly aligned to range
        val dayLabelFmt = SimpleDateFormat(
            if (dateRange == UsageDateRange.THIRTY_DAYS || dateRange == UsageDateRange.ALL_TIME) "dd/MM" else "EEE",
            Locale.getDefault()
        )
        val dailyTrend = when (dateRange) {
            UsageDateRange.TODAY -> {
                val key = dateKeyFor(todayStart)
                val b = dailyBuckets[key]
                listOf(
                    DailyTrendPoint(
                        dateKey = key,
                        shortLabel = "Today",
                        activeDurationMs = b?.activeDurationMs ?: 0L,
                        sessionCount = b?.sessionCount ?: 0
                    )
                )
            }
            UsageDateRange.SEVEN_DAYS -> {
                (6 downTo 0).map { daysAgo ->
                    val dMs = todayStart - (daysAgo * MILLIS_PER_DAY)
                    val key = dateKeyFor(dMs)
                    val b = dailyBuckets[key]
                    DailyTrendPoint(
                        dateKey = key,
                        shortLabel = dayLabelFmt.format(Date(dMs)),
                        activeDurationMs = b?.activeDurationMs ?: 0L,
                        sessionCount = b?.sessionCount ?: 0
                    )
                }
            }
            UsageDateRange.THIRTY_DAYS -> {
                (13 downTo 0).map { daysAgo ->
                    val dMs = todayStart - (daysAgo * MILLIS_PER_DAY)
                    val key = dateKeyFor(dMs)
                    val b = dailyBuckets[key]
                    DailyTrendPoint(
                        dateKey = key,
                        shortLabel = dayLabelFmt.format(Date(dMs)),
                        activeDurationMs = b?.activeDurationMs ?: 0L,
                        sessionCount = b?.sessionCount ?: 0
                    )
                }
            }
            UsageDateRange.ALL_TIME -> {
                matchingBuckets.takeLast(14).map { b ->
                    DailyTrendPoint(
                        dateKey = b.dateKey,
                        shortLabel = dayLabelFmt.format(Date(b.dayStartMs)),
                        activeDurationMs = b.activeDurationMs,
                        sessionCount = b.sessionCount
                    )
                }
            }
        }

        val maxHourVal = hourlyTotals.maxOrNull() ?: 0L
        val peakHour = if (maxHourVal > 0L) hourlyTotals.indices.maxByOrNull { hourlyTotals[it] } else null

        // Weekly comparison: current 7 days vs previous 7 days
        val currentWeekStart = todayStart - (6L * MILLIS_PER_DAY)
        val prevWeekStart = currentWeekStart - (7L * MILLIS_PER_DAY)
        val currentWeekMs = dailyBuckets.values
            .filter { it.dayStartMs in currentWeekStart..(todayStart + MILLIS_PER_DAY) }
            .sumOf { it.activeDurationMs }
        val previousWeekMs = dailyBuckets.values
            .filter { it.dayStartMs >= prevWeekStart && it.dayStartMs < currentWeekStart }
            .sumOf { it.activeDurationMs }
        val diffMs = currentWeekMs - previousWeekMs
        val pctChange = if (previousWeekMs > 0L) {
            ((diffMs.toFloat() / previousWeekMs.toFloat()) * 100f)
        } else null

        val matchingSessions = sessions.filter { it.startMs >= rangeStartMs }
        val effectiveSessionCount = maxOf(totalSessionsFromBuckets, matchingSessions.size)
        val avgSessionMs = if (matchingSessions.isNotEmpty()) {
            matchingSessions.sumOf { it.durationMs } / matchingSessions.size
        } else if (totalAppUsageMs > 0L && effectiveSessionCount > 0) {
            totalAppUsageMs / effectiveSessionCount
        } else null
        val longestSessionMs = matchingSessions.maxOfOrNull { it.durationMs }
            ?: if (totalAppUsageMs > 0L && effectiveSessionCount == 1) totalAppUsageMs else null

        val hasData = totalAppUsageMs > 0L ||
            effectiveSessionCount > 0 ||
            totalGpsMs > 0L ||
            totalCameraCaptures > 0 ||
            totalWeatherReports > 0 ||
            totalExports > 0 ||
            featureSummaries.any { it.visits > 0 }

        return UsageDashboardSnapshot(
            dateRange = dateRange,
            reportingPeriodLabel = dateRange.reportingLabel,
            lastUpdatedMs = nowMs,
            totalAppUsageMs = totalAppUsageMs,
            appSessionCount = effectiveSessionCount,
            averageDailyUsageMs = avgDailyMs,
            mostUsedFeature = mostUsed,
            totalActiveTrackingMs = totalGpsMs,
            cameraUsageMs = cameraUsageMs,
            screenOnDurationMs = totalScreenOnMs,
            featureSummaries = featureSummaries,
            dailyTrend = dailyTrend,
            hourlyActivityMs = hourlyTotals.toList(),
            peakHour = peakHour,
            weeklyComparison = WeeklyComparisonSummary(
                currentWeekDurationMs = currentWeekMs,
                previousWeekDurationMs = previousWeekMs,
                differenceMs = diffMs,
                percentChange = pctChange,
                hasPreviousWeekData = previousWeekMs > 0L
            ),
            sessionAnalytics = SessionAnalyticsSummary(
                totalSessions = effectiveSessionCount,
                averageSessionMs = avgSessionMs,
                longestSessionMs = longestSessionMs,
                recentSessions = matchingSessions.take(12)
            ),
            fieldActivity = FieldActivitySummary(
                totalGpsTrackingMs = totalGpsMs,
                activeTrackingSessions = totalGpsSessions,
                distanceTravelledMetres = if (anyReliableDistance) totalDistanceM else null,
                surveySessionDurationMs = totalSurveyMs,
                cameraCaptureCount = totalCameraCaptures,
                videoRecordingDurationMs = totalVideoMs,
                weatherReportCount = totalWeatherReports,
                screenshotPdfExportCount = totalExports
            ),
            hasAnyRecordedData = hasData
        )
    }

    private fun getOrCreateBucketLocked(epochMs: Long): DailyUsageBucket {
        val dayStart = startOfDayMs(epochMs)
        val key = dateKeyFor(dayStart)
        return dailyBuckets.getOrPut(key) {
            DailyUsageBucket(dateKey = key, dayStartMs = dayStart)
        }
    }

    private fun bumpRevisionLocked() {
        _dataRevision.value = _dataRevision.value + 1L
    }

    private fun flushToDiskLocked(force: Boolean, nowMs: Long) {
        if (!dirty) return
        if (!force && (nowMs - lastFlushMs) < BATCH_FLUSH_INTERVAL_MS) return

        // Trim oldest buckets beyond retention window (180 days)
        if (dailyBuckets.size > MAX_STORED_DAYS) {
            val keysToDrop = dailyBuckets.values
                .sortedBy { it.dayStartMs }
                .take(dailyBuckets.size - MAX_STORED_DAYS)
                .map { it.dateKey }
            keysToDrop.forEach { dailyBuckets.remove(it) }
        }

        try {
            val bucketsArray = JSONArray()
            dailyBuckets.values.forEach { b ->
                bucketsArray.put(encodeBucket(b))
            }
            val sessionsArray = JSONArray()
            sessions.take(MAX_STORED_SESSIONS).forEach { s ->
                sessionsArray.put(
                    JSONObject().apply {
                        put("id", s.id)
                        put("startMs", s.startMs)
                        put("endMs", s.endMs)
                        put("durationMs", s.durationMs)
                        put("primaryFeatureId", s.primaryFeatureId)
                        put("screenOnMs", s.screenOnMs)
                    }
                )
            }
            prefs.edit()
                .putString(KEY_BUCKETS_JSON, bucketsArray.toString())
                .putString(KEY_SESSIONS_JSON, sessionsArray.toString())
                .apply()
            lastFlushMs = nowMs
            dirty = false
        } catch (_: Throwable) {}
    }

    private fun loadFromDiskLocked() {
        dailyBuckets.clear()
        sessions.clear()
        try {
            val bucketsRaw = prefs.getString(KEY_BUCKETS_JSON, null)
            if (!bucketsRaw.isNullOrBlank()) {
                val arr = JSONArray(bucketsRaw)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val bucket = decodeBucket(obj) ?: continue
                    dailyBuckets[bucket.dateKey] = bucket
                }
            }
            val sessionsRaw = prefs.getString(KEY_SESSIONS_JSON, null)
            if (!sessionsRaw.isNullOrBlank()) {
                val arr = JSONArray(sessionsRaw)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    sessions.add(
                        UsageSessionRecord(
                            id = obj.optString("id", UUID.randomUUID().toString().take(8)),
                            startMs = obj.optLong("startMs", 0L),
                            endMs = obj.optLong("endMs", 0L),
                            durationMs = obj.optLong("durationMs", 0L),
                            primaryFeatureId = obj.optString("primaryFeatureId", CtecsFeatureModule.HOME.id),
                            screenOnMs = obj.optLong("screenOnMs", 0L)
                        )
                    )
                }
            }
        } catch (_: Throwable) {}
    }

    private fun encodeBucket(b: DailyUsageBucket): JSONObject = JSONObject().apply {
        put("dateKey", b.dateKey)
        put("dayStartMs", b.dayStartMs)
        put("activeDurationMs", b.activeDurationMs)
        put("sessionCount", b.sessionCount)
        put("hourly", JSONArray().apply { b.hourlyDurationMs.forEach { put(it) } })
        put("featureDurations", JSONObject().apply { b.featureDurationsMs.forEach { (k, v) -> put(k, v) } })
        put("featureVisits", JSONObject().apply { b.featureVisits.forEach { (k, v) -> put(k, v) } })
        put("featureLastAccess", JSONObject().apply { b.featureLastAccessMs.forEach { (k, v) -> put(k, v) } })
        put("gpsTrackingDurationMs", b.gpsTrackingDurationMs)
        put("gpsTrackingSessions", b.gpsTrackingSessions)
        put("distanceTravelledMetres", b.distanceTravelledMetres)
        put("hasReliableDistance", b.hasReliableDistance)
        put("surveyDurationMs", b.surveyDurationMs)
        put("cameraCaptureCount", b.cameraCaptureCount)
        put("videoRecordingDurationMs", b.videoRecordingDurationMs)
        put("weatherReportCount", b.weatherReportCount)
        put("screenshotPdfExportCount", b.screenshotPdfExportCount)
        put("screenOnDurationMs", b.screenOnDurationMs)
    }

    private fun decodeBucket(obj: JSONObject): DailyUsageBucket? {
        val key = obj.optString("dateKey", "")
        if (key.isBlank()) return null
        val hourlyArr = obj.optJSONArray("hourly")
        val hourly = MutableList(24) { idx ->
            if (hourlyArr != null && idx < hourlyArr.length()) hourlyArr.optLong(idx, 0L) else 0L
        }
        val durations = HashMap<String, Long>()
        obj.optJSONObject("featureDurations")?.let { mapObj ->
            val iter = mapObj.keys()
            while (iter.hasNext()) {
                val k = iter.next()
                durations[k] = mapObj.optLong(k, 0L)
            }
        }
        val visits = HashMap<String, Int>()
        obj.optJSONObject("featureVisits")?.let { mapObj ->
            val iter = mapObj.keys()
            while (iter.hasNext()) {
                val k = iter.next()
                visits[k] = mapObj.optInt(k, 0)
            }
        }
        val lastAccess = HashMap<String, Long>()
        obj.optJSONObject("featureLastAccess")?.let { mapObj ->
            val iter = mapObj.keys()
            while (iter.hasNext()) {
                val k = iter.next()
                lastAccess[k] = mapObj.optLong(k, 0L)
            }
        }
        return DailyUsageBucket(
            dateKey = key,
            dayStartMs = obj.optLong("dayStartMs", 0L),
            activeDurationMs = obj.optLong("activeDurationMs", 0L),
            sessionCount = obj.optInt("sessionCount", 0),
            hourlyDurationMs = hourly,
            featureDurationsMs = durations,
            featureVisits = visits,
            featureLastAccessMs = lastAccess,
            gpsTrackingDurationMs = obj.optLong("gpsTrackingDurationMs", 0L),
            gpsTrackingSessions = obj.optInt("gpsTrackingSessions", 0),
            distanceTravelledMetres = obj.optDouble("distanceTravelledMetres", 0.0),
            hasReliableDistance = obj.optBoolean("hasReliableDistance", false),
            surveyDurationMs = obj.optLong("surveyDurationMs", 0L),
            cameraCaptureCount = obj.optInt("cameraCaptureCount", 0),
            videoRecordingDurationMs = obj.optLong("videoRecordingDurationMs", 0L),
            weatherReportCount = obj.optInt("weatherReportCount", 0),
            screenshotPdfExportCount = obj.optInt("screenshotPdfExportCount", 0),
            screenOnDurationMs = obj.optLong("screenOnDurationMs", 0L)
        )
    }

    companion object {
        const val PREFS_NAME = "ctecs_local_usage_analytics_v1"
        private const val KEY_COLLECTION_ENABLED = "analytics_collection_enabled"
        private const val KEY_BUCKETS_JSON = "daily_buckets_json"
        private const val KEY_SESSIONS_JSON = "sessions_json"

        private const val BATCH_FLUSH_INTERVAL_MS = 5_000L
        private const val MIN_RECORDED_SESSION_MS = 1_000L
        private const val MAX_SINGLE_SPAN_MS = 8L * 60L * 60L * 1000L // 8h safety cap
        private const val MAX_STORED_DAYS = 180
        private const val MAX_STORED_SESSIONS = 120
        private const val MILLIS_PER_DAY = 24L * 60L * 60L * 1000L

        private const val MAX_RELIABLE_DISTANCE_ACCURACY_M = 25.0f
        private const val MIN_RELIABLE_STEP_METRES = 1.0
        private const val MAX_RELIABLE_SPEED_MPS = 150.0

        @Volatile
        private var instance: LocalUsageAnalyticsStore? = null

        fun getInstance(context: Context): LocalUsageAnalyticsStore {
            return instance ?: synchronized(this) {
                instance ?: LocalUsageAnalyticsStore(context.applicationContext).also {
                    instance = it
                }
            }
        }

        fun startOfDayMs(epochMs: Long): Long {
            val cal = Calendar.getInstance().apply {
                timeInMillis = epochMs
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            return cal.timeInMillis
        }

        fun dateKeyFor(epochMs: Long): String {
            return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(epochMs))
        }
    }
}
