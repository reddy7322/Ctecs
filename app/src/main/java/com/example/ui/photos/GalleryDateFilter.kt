package com.example.ui.photos

import com.example.data.PhotoRecordEntity
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Date filter categories supported by the Gallery.
 * Quick filters resolve relative to the device's current local calendar & timezone.
 * Advanced filters support explicit Day, Week, Month, Year, and Custom date ranges.
 */
enum class GalleryDateFilterKind(val storageKey: String, val label: String) {
    ALL_TIME("ALL_TIME", "All Time"),
    TODAY("TODAY", "Today"),
    YESTERDAY("YESTERDAY", "Yesterday"),
    LAST_7_DAYS("LAST_7_DAYS", "Last 7 Days"),
    THIS_WEEK("THIS_WEEK", "This Week"),
    LAST_30_DAYS("LAST_30_DAYS", "Last 30 Days"),
    THIS_MONTH("THIS_MONTH", "This Month"),
    LAST_3_MONTHS("LAST_3_MONTHS", "Last 3 Months"),
    THIS_YEAR("THIS_YEAR", "This Year"),
    CUSTOM_DAY("CUSTOM_DAY", "Daily"),
    CUSTOM_WEEK("CUSTOM_WEEK", "Weekly"),
    CUSTOM_MONTH("CUSTOM_MONTH", "Monthly"),
    CUSTOM_YEAR("CUSTOM_YEAR", "Yearly"),
    CUSTOM_RANGE("CUSTOM_RANGE", "Custom Range");

    val isQuickPreset: Boolean
        get() = when (this) {
            ALL_TIME, TODAY, YESTERDAY, LAST_7_DAYS, THIS_WEEK,
            LAST_30_DAYS, THIS_MONTH, LAST_3_MONTHS, THIS_YEAR -> true
            else -> false
        }

    companion object {
        val QUICK_PRESETS: List<GalleryDateFilterKind> = listOf(
            ALL_TIME,
            TODAY,
            YESTERDAY,
            LAST_7_DAYS,
            THIS_WEEK,
            LAST_30_DAYS,
            THIS_MONTH,
            LAST_3_MONTHS,
            THIS_YEAR
        )

        val ADVANCED_MODES: List<GalleryDateFilterKind> = listOf(
            CUSTOM_DAY,
            CUSTOM_WEEK,
            CUSTOM_MONTH,
            CUSTOM_YEAR,
            CUSTOM_RANGE
        )

        fun fromStorageKey(raw: String?): GalleryDateFilterKind {
            return entries.firstOrNull {
                it.storageKey.equals(raw, ignoreCase = true) || it.name.equals(raw, ignoreCase = true)
            } ?: ALL_TIME
        }
    }
}

/**
 * Resolved inclusive [startMs, endMs] epoch-millisecond window in a specific timezone.
 */
data class DateRangeBounds(
    val startMs: Long,
    val endMs: Long
) {
    fun contains(timestampMs: Long): Boolean = timestampMs in startMs..endMs
}

/**
 * Persistent Gallery date filter state.
 * Always filters using original media capture timestamp (`PhotoRecordEntity.timestamp`),
 * never file modification time, and evaluates day/week/month/year bounds in the active timezone.
 */
data class GalleryDateFilter(
    val kind: GalleryDateFilterKind = GalleryDateFilterKind.ALL_TIME,
    val startDateMs: Long? = null,
    val endDateMs: Long? = null,
    val year: Int? = null,
    val monthZeroBased: Int? = null
) {
    val isActive: Boolean
        get() = kind != GalleryDateFilterKind.ALL_TIME

    fun resolveBounds(
        nowMs: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault(),
        locale: Locale = Locale.getDefault()
    ): DateRangeBounds? {
        return when (kind) {
            GalleryDateFilterKind.ALL_TIME -> null
            GalleryDateFilterKind.TODAY -> {
                val start = startOfDayMillis(nowMs, timeZone, locale)
                DateRangeBounds(start, endOfDayMillis(nowMs, timeZone, locale))
            }
            GalleryDateFilterKind.YESTERDAY -> {
                val cal = newCalendar(nowMs, timeZone, locale).apply {
                    add(Calendar.DAY_OF_YEAR, -1)
                }
                val t = cal.timeInMillis
                DateRangeBounds(startOfDayMillis(t, timeZone, locale), endOfDayMillis(t, timeZone, locale))
            }
            GalleryDateFilterKind.LAST_7_DAYS -> {
                val cal = newCalendar(nowMs, timeZone, locale).apply {
                    add(Calendar.DAY_OF_YEAR, -6)
                }
                DateRangeBounds(
                    startOfDayMillis(cal.timeInMillis, timeZone, locale),
                    endOfDayMillis(nowMs, timeZone, locale)
                )
            }
            GalleryDateFilterKind.THIS_WEEK -> {
                val weekStart = startOfWeekMondayMillis(nowMs, timeZone, locale)
                val weekEnd = newCalendar(weekStart, timeZone, locale).apply {
                    add(Calendar.DAY_OF_YEAR, 6)
                }.timeInMillis
                DateRangeBounds(weekStart, endOfDayMillis(weekEnd, timeZone, locale))
            }
            GalleryDateFilterKind.LAST_30_DAYS -> {
                val cal = newCalendar(nowMs, timeZone, locale).apply {
                    add(Calendar.DAY_OF_YEAR, -29)
                }
                DateRangeBounds(
                    startOfDayMillis(cal.timeInMillis, timeZone, locale),
                    endOfDayMillis(nowMs, timeZone, locale)
                )
            }
            GalleryDateFilterKind.THIS_MONTH -> {
                val cal = newCalendar(nowMs, timeZone, locale)
                monthBounds(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), timeZone, locale)
            }
            GalleryDateFilterKind.LAST_3_MONTHS -> {
                val cal = newCalendar(nowMs, timeZone, locale).apply {
                    add(Calendar.MONTH, -2)
                    set(Calendar.DAY_OF_MONTH, 1)
                }
                DateRangeBounds(
                    startOfDayMillis(cal.timeInMillis, timeZone, locale),
                    endOfDayMillis(nowMs, timeZone, locale)
                )
            }
            GalleryDateFilterKind.THIS_YEAR -> {
                val cal = newCalendar(nowMs, timeZone, locale)
                yearBounds(cal.get(Calendar.YEAR), timeZone, locale)
            }
            GalleryDateFilterKind.CUSTOM_DAY -> {
                val anchor = startDateMs ?: nowMs
                DateRangeBounds(
                    startOfDayMillis(anchor, timeZone, locale),
                    endOfDayMillis(anchor, timeZone, locale)
                )
            }
            GalleryDateFilterKind.CUSTOM_WEEK -> {
                val anchor = startDateMs ?: nowMs
                val weekStart = startOfWeekMondayMillis(anchor, timeZone, locale)
                val weekEnd = newCalendar(weekStart, timeZone, locale).apply {
                    add(Calendar.DAY_OF_YEAR, 6)
                }.timeInMillis
                DateRangeBounds(weekStart, endOfDayMillis(weekEnd, timeZone, locale))
            }
            GalleryDateFilterKind.CUSTOM_MONTH -> {
                val nowCal = newCalendar(nowMs, timeZone, locale)
                val targetYear = year ?: nowCal.get(Calendar.YEAR)
                val targetMonth = (monthZeroBased ?: nowCal.get(Calendar.MONTH)).coerceIn(0, 11)
                monthBounds(targetYear, targetMonth, timeZone, locale)
            }
            GalleryDateFilterKind.CUSTOM_YEAR -> {
                val nowCal = newCalendar(nowMs, timeZone, locale)
                val targetYear = year ?: nowCal.get(Calendar.YEAR)
                yearBounds(targetYear, timeZone, locale)
            }
            GalleryDateFilterKind.CUSTOM_RANGE -> {
                val rawStart = startDateMs ?: nowMs
                val rawEnd = endDateMs ?: rawStart
                val minMs = minOf(rawStart, rawEnd)
                val maxMs = maxOf(rawStart, rawEnd)
                DateRangeBounds(
                    startOfDayMillis(minMs, timeZone, locale),
                    endOfDayMillis(maxMs, timeZone, locale)
                )
            }
        }
    }

    fun matches(
        item: PhotoRecordEntity,
        nowMs: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault(),
        locale: Locale = Locale.getDefault()
    ): Boolean {
        val bounds = resolveBounds(nowMs = nowMs, timeZone = timeZone, locale = locale) ?: return true
        val captureTs = resolveOriginalCaptureTimestampMs(item)
        if (captureTs < MIN_VALID_CAPTURE_TIMESTAMP_MS) return false
        return bounds.contains(captureTs)
    }

    fun displayLabel(
        timeZone: TimeZone = TimeZone.getDefault(),
        locale: Locale = Locale.US
    ): String {
        val dayFmt = SimpleDateFormat("dd MMM", locale).apply { this.timeZone = timeZone }
        val fullDayFmt = SimpleDateFormat("dd MMM yyyy", locale).apply { this.timeZone = timeZone }
        val monthFmt = SimpleDateFormat("MMM yyyy", locale).apply { this.timeZone = timeZone }

        return when (kind) {
            GalleryDateFilterKind.CUSTOM_DAY -> {
                val anchor = startDateMs ?: return kind.label
                fullDayFmt.format(Date(anchor))
            }
            GalleryDateFilterKind.CUSTOM_WEEK -> {
                val anchor = startDateMs ?: return kind.label
                val start = startOfWeekMondayMillis(anchor, timeZone, locale)
                val end = newCalendar(start, timeZone, locale).apply { add(Calendar.DAY_OF_YEAR, 6) }.timeInMillis
                "${dayFmt.format(Date(start))}–${dayFmt.format(Date(end))}"
            }
            GalleryDateFilterKind.CUSTOM_MONTH -> {
                val cal = newCalendar(System.currentTimeMillis(), timeZone, locale).apply {
                    if (year != null) set(Calendar.YEAR, year)
                    if (monthZeroBased != null) set(Calendar.MONTH, monthZeroBased.coerceIn(0, 11))
                    set(Calendar.DAY_OF_MONTH, 1)
                }
                monthFmt.format(cal.time)
            }
            GalleryDateFilterKind.CUSTOM_YEAR -> {
                (year ?: Calendar.getInstance(timeZone, locale).get(Calendar.YEAR)).toString()
            }
            GalleryDateFilterKind.CUSTOM_RANGE -> {
                val s = startDateMs ?: return kind.label
                val e = endDateMs ?: s
                val minMs = minOf(s, e)
                val maxMs = maxOf(s, e)
                val sCal = newCalendar(minMs, timeZone, locale)
                val eCal = newCalendar(maxMs, timeZone, locale)
                if (sCal.get(Calendar.YEAR) == eCal.get(Calendar.YEAR)) {
                    "${dayFmt.format(Date(minMs))}–${fullDayFmt.format(Date(maxMs))}"
                } else {
                    "${fullDayFmt.format(Date(minMs))}–${fullDayFmt.format(Date(maxMs))}"
                }
            }
            else -> kind.label
        }
    }

    fun toStorageJson(): String {
        return JSONObject().apply {
            put("kind", kind.storageKey)
            if (startDateMs != null) put("startDateMs", startDateMs)
            if (endDateMs != null) put("endDateMs", endDateMs)
            if (year != null) put("year", year)
            if (monthZeroBased != null) put("monthZeroBased", monthZeroBased)
        }.toString()
    }

    companion object {
        const val MIN_VALID_CAPTURE_TIMESTAMP_MS = 946_684_800_000L // Jan 1, 2000

        val ALL_TIME = GalleryDateFilter(kind = GalleryDateFilterKind.ALL_TIME)

        /**
         * Returns the authoritative capture timestamp recorded with the media entry.
         * Never falls back to filesystem last-modified timestamps.
         */
        fun resolveOriginalCaptureTimestampMs(item: PhotoRecordEntity): Long {
            return item.timestamp
        }

        fun fromStorageJson(raw: String?): GalleryDateFilter {
            if (raw.isNullOrBlank()) return ALL_TIME
            return try {
                val obj = JSONObject(raw)
                val kind = GalleryDateFilterKind.fromStorageKey(obj.optString("kind", null))
                GalleryDateFilter(
                    kind = kind,
                    startDateMs = if (obj.has("startDateMs") && !obj.isNull("startDateMs")) {
                        obj.optLong("startDateMs")
                    } else null,
                    endDateMs = if (obj.has("endDateMs") && !obj.isNull("endDateMs")) {
                        obj.optLong("endDateMs")
                    } else null,
                    year = if (obj.has("year") && !obj.isNull("year")) obj.optInt("year") else null,
                    monthZeroBased = if (obj.has("monthZeroBased") && !obj.isNull("monthZeroBased")) {
                        obj.optInt("monthZeroBased").coerceIn(0, 11)
                    } else null
                )
            } catch (_: Exception) {
                ALL_TIME
            }
        }

        fun newCalendar(timeMs: Long, timeZone: TimeZone, locale: Locale): Calendar {
            return Calendar.getInstance(timeZone, locale).apply {
                timeInMillis = timeMs
            }
        }

        fun startOfDayMillis(timeMs: Long, timeZone: TimeZone, locale: Locale): Long {
            return newCalendar(timeMs, timeZone, locale).apply {
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
        }

        fun endOfDayMillis(timeMs: Long, timeZone: TimeZone, locale: Locale): Long {
            return newCalendar(timeMs, timeZone, locale).apply {
                set(Calendar.HOUR_OF_DAY, 23)
                set(Calendar.MINUTE, 59)
                set(Calendar.SECOND, 59)
                set(Calendar.MILLISECOND, 999)
            }.timeInMillis
        }

        fun startOfWeekMondayMillis(timeMs: Long, timeZone: TimeZone, locale: Locale): Long {
            val cal = newCalendar(timeMs, timeZone, locale)
            cal.firstDayOfWeek = Calendar.MONDAY
            val dayOfWeek = cal.get(Calendar.DAY_OF_WEEK)
            val daysFromMonday = (dayOfWeek - Calendar.MONDAY + 7) % 7
            cal.add(Calendar.DAY_OF_YEAR, -daysFromMonday)
            cal.set(Calendar.HOUR_OF_DAY, 0)
            cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            return cal.timeInMillis
        }

        private fun monthBounds(
            year: Int,
            monthZeroBased: Int,
            timeZone: TimeZone,
            locale: Locale
        ): DateRangeBounds {
            val startCal = Calendar.getInstance(timeZone, locale).apply {
                set(Calendar.YEAR, year)
                set(Calendar.MONTH, monthZeroBased)
                set(Calendar.DAY_OF_MONTH, 1)
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            val endCal = Calendar.getInstance(timeZone, locale).apply {
                set(Calendar.YEAR, year)
                set(Calendar.MONTH, monthZeroBased)
                set(Calendar.DAY_OF_MONTH, 1)
                set(Calendar.DAY_OF_MONTH, getActualMaximum(Calendar.DAY_OF_MONTH))
                set(Calendar.HOUR_OF_DAY, 23)
                set(Calendar.MINUTE, 59)
                set(Calendar.SECOND, 59)
                set(Calendar.MILLISECOND, 999)
            }
            return DateRangeBounds(startCal.timeInMillis, endCal.timeInMillis)
        }

        private fun yearBounds(year: Int, timeZone: TimeZone, locale: Locale): DateRangeBounds {
            val startCal = Calendar.getInstance(timeZone, locale).apply {
                set(Calendar.YEAR, year)
                set(Calendar.MONTH, Calendar.JANUARY)
                set(Calendar.DAY_OF_MONTH, 1)
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            val endCal = Calendar.getInstance(timeZone, locale).apply {
                set(Calendar.YEAR, year)
                set(Calendar.MONTH, Calendar.DECEMBER)
                set(Calendar.DAY_OF_MONTH, 31)
                set(Calendar.HOUR_OF_DAY, 23)
                set(Calendar.MINUTE, 59)
                set(Calendar.SECOND, 59)
                set(Calendar.MILLISECOND, 999)
            }
            return DateRangeBounds(startCal.timeInMillis, endCal.timeInMillis)
        }

        /**
         * Converts a date chosen via Material/native DatePickerDialog (year, monthZeroBased, dayOfMonth)
         * into epoch ms at local start of day in [timeZone].
         */
        fun localDateToStartMillis(
            year: Int,
            monthZeroBased: Int,
            dayOfMonth: Int,
            timeZone: TimeZone = TimeZone.getDefault(),
            locale: Locale = Locale.getDefault()
        ): Long {
            return Calendar.getInstance(timeZone, locale).apply {
                set(Calendar.YEAR, year)
                set(Calendar.MONTH, monthZeroBased)
                set(Calendar.DAY_OF_MONTH, dayOfMonth)
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
        }
    }
}

/**
 * Pure filtering helper that combines date range filter (capture timestamp), media tab, and text search.
 */
fun filterGalleryMediaByDate(
    items: List<PhotoRecordEntity>,
    dateFilter: GalleryDateFilter,
    nowMs: Long = System.currentTimeMillis(),
    timeZone: TimeZone = TimeZone.getDefault(),
    locale: Locale = Locale.getDefault()
): List<PhotoRecordEntity> {
    if (!dateFilter.isActive) return items
    val bounds = dateFilter.resolveBounds(nowMs = nowMs, timeZone = timeZone, locale = locale) ?: return items
    return items.filter { item ->
        val ts = GalleryDateFilter.resolveOriginalCaptureTimestampMs(item)
        ts >= GalleryDateFilter.MIN_VALID_CAPTURE_TIMESTAMP_MS && bounds.contains(ts)
    }
}
