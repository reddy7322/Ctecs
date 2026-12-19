package com.example.analytics

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class UsageDateRange(val label: String, val reportingLabel: String, val daysCount: Int?) {
    TODAY("Today", "Today", 1),
    SEVEN_DAYS("7 Days", "Last 7 Days", 7),
    THIRTY_DAYS("30 Days", "Last 30 Days", 30),
    ALL_TIME("All Time", "All Recorded History", null)
}

/**
 * All 12 CTECS modules tracked locally for Usage Statistics.
 */
enum class CtecsFeatureModule(val id: String, val displayName: String, val colorHex: Long) {
    HOME("home", "Home", 0xFF38BDF8),
    CAMERA("camera", "Camera", 0xFF60A5FA),
    GALLERY("gallery", "Gallery", 0xFF818CF8),
    GPS_MINI_MAP("gps_mini_map", "GPS & Mini-Map", 0xFF34D399),
    SURVEY("survey", "Survey", 0xFF2DD4BF),
    CHAINAGE_CALIBRATION("chainage_calibration", "Chainage Calibration", 0xFFF59E0B),
    WEATHER("weather", "Weather", 0xFF0EA5E9),
    DPR("dpr", "DPR", 0xFFA78BFA),
    NOTES("notes", "Notes", 0xFFF472B6),
    TOOLS("tools", "Tools", 0xFFFB923C),
    SETTINGS("settings", "Settings", 0xFF94A3B8),
    BEGINNER_GUIDE("beginner_guide", "Beginner Guide", 0xFF22C55E);

    companion object {
        fun fromId(id: String): CtecsFeatureModule? = entries.firstOrNull { it.id == id }
    }
}

data class UsageSessionRecord(
    val id: String,
    val startMs: Long,
    val endMs: Long,
    val durationMs: Long,
    val primaryFeatureId: String,
    val screenOnMs: Long
) {
    val primaryFeature: CtecsFeatureModule
        get() = CtecsFeatureModule.fromId(primaryFeatureId) ?: CtecsFeatureModule.HOME
}

data class DailyUsageBucket(
    val dateKey: String,
    val dayStartMs: Long,
    val activeDurationMs: Long = 0L,
    val sessionCount: Int = 0,
    val hourlyDurationMs: List<Long> = List(24) { 0L },
    val featureDurationsMs: Map<String, Long> = emptyMap(),
    val featureVisits: Map<String, Int> = emptyMap(),
    val featureLastAccessMs: Map<String, Long> = emptyMap(),
    val gpsTrackingDurationMs: Long = 0L,
    val gpsTrackingSessions: Int = 0,
    val distanceTravelledMetres: Double = 0.0,
    val hasReliableDistance: Boolean = false,
    val surveyDurationMs: Long = 0L,
    val cameraCaptureCount: Int = 0,
    val videoRecordingDurationMs: Long = 0L,
    val weatherReportCount: Int = 0,
    val screenshotPdfExportCount: Int = 0,
    val screenOnDurationMs: Long = 0L
)

data class FeatureUsageSummary(
    val module: CtecsFeatureModule,
    val visits: Int,
    val activeDurationMs: Long,
    val percentage: Float,
    val lastAccessedMs: Long?
)

data class DailyTrendPoint(
    val dateKey: String,
    val shortLabel: String,
    val activeDurationMs: Long,
    val sessionCount: Int
)

data class WeeklyComparisonSummary(
    val currentWeekDurationMs: Long,
    val previousWeekDurationMs: Long,
    val differenceMs: Long,
    val percentChange: Float?,
    val hasPreviousWeekData: Boolean
)

data class SessionAnalyticsSummary(
    val totalSessions: Int,
    val averageSessionMs: Long?,
    val longestSessionMs: Long?,
    val recentSessions: List<UsageSessionRecord>
)

data class FieldActivitySummary(
    val totalGpsTrackingMs: Long,
    val activeTrackingSessions: Int,
    val distanceTravelledMetres: Double?,
    val surveySessionDurationMs: Long,
    val cameraCaptureCount: Int,
    val videoRecordingDurationMs: Long,
    val weatherReportCount: Int,
    val screenshotPdfExportCount: Int
)

data class UsageDashboardSnapshot(
    val dateRange: UsageDateRange,
    val reportingPeriodLabel: String,
    val lastUpdatedMs: Long,
    val totalAppUsageMs: Long,
    val appSessionCount: Int,
    val averageDailyUsageMs: Long?,
    val mostUsedFeature: CtecsFeatureModule?,
    val totalActiveTrackingMs: Long,
    val cameraUsageMs: Long,
    val screenOnDurationMs: Long,
    val featureSummaries: List<FeatureUsageSummary>,
    val dailyTrend: List<DailyTrendPoint>,
    val hourlyActivityMs: List<Long>,
    val peakHour: Int?,
    val weeklyComparison: WeeklyComparisonSummary,
    val sessionAnalytics: SessionAnalyticsSummary,
    val fieldActivity: FieldActivitySummary,
    val hasAnyRecordedData: Boolean
)

object UsageFormatters {
    fun formatDuration(ms: Long?): String {
        if (ms == null || ms <= 0L) return "N/A"
        val totalSeconds = ms / 1_000L
        if (totalSeconds < 60L) return "${totalSeconds}s"
        val totalMinutes = totalSeconds / 60L
        val hours = totalMinutes / 60L
        val minutes = totalMinutes % 60L
        return when {
            hours > 0L && minutes > 0L -> "${hours}h ${minutes}m"
            hours > 0L -> "${hours}h"
            else -> "${minutes}m"
        }
    }

    fun formatDurationCompact(ms: Long): String {
        if (ms <= 0L) return "0m"
        val totalSeconds = ms / 1_000L
        if (totalSeconds < 60L) return "${totalSeconds}s"
        val totalMinutes = totalSeconds / 60L
        val hours = totalMinutes / 60L
        val minutes = totalMinutes % 60L
        return if (hours > 0L) "${hours}h ${minutes}m" else "${minutes}m"
    }

    fun formatDistance(metres: Double?): String {
        if (metres == null || metres <= 0.0 || metres.isNaN() || metres.isInfinite()) return "N/A"
        return if (metres >= 1000.0) {
            String.format(Locale.US, "%.2f km", metres / 1000.0)
        } else {
            String.format(Locale.US, "%.0f m", metres)
        }
    }

    fun formatLastAccessed(epochMs: Long?): String {
        if (epochMs == null || epochMs <= 0L) return "Never"
        return SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()).format(Date(epochMs))
    }

    fun formatHourRange(hour: Int?): String {
        if (hour == null || hour !in 0..23) return "N/A"
        val next = (hour + 1) % 24
        return String.format(Locale.US, "%02d:00–%02d:00", hour, next)
    }
}
