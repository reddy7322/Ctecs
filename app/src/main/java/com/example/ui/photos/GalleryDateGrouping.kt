package com.example.ui.photos

import com.example.data.PhotoRecordEntity
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

enum class GalleryDisplayMode(
    val prefValue: String,
    val label: String
) {
    BIG_THUMBNAILS("BIG_THUMBNAILS", "Big Thumbnails"),
    MEDIUM_THUMBNAILS("MEDIUM_THUMBNAILS", "Medium Thumbnails"),
    DETAILS("DETAILS", "Details View");

    fun next(): GalleryDisplayMode = when (this) {
        BIG_THUMBNAILS -> MEDIUM_THUMBNAILS
        MEDIUM_THUMBNAILS -> DETAILS
        DETAILS -> BIG_THUMBNAILS
    }

    companion object {
        fun fromPrefValue(raw: String?): GalleryDisplayMode {
            return when (raw?.trim()?.uppercase(Locale.US)) {
                "MEDIUM_THUMBNAILS", "MEDIUM" -> MEDIUM_THUMBNAILS
                "DETAILS", "DETAIL", "LIST", "CARD" -> DETAILS
                else -> BIG_THUMBNAILS
            }
        }
    }
}

enum class GalleryGroupMode(
    val prefValue: String,
    val label: String
) {
    NONE("None", "All Media"),
    DAY("Day", "Day-wise"),
    WEEK("Week", "Week-wise"),
    MONTH("Month_Year", "Month-wise"),
    HIGHWAY("Highway", "By Highway"),
    ACTIVITY("Activity", "By Activity");

    companion object {
        fun fromPrefValue(raw: String?): GalleryGroupMode {
            return when (raw?.trim()?.lowercase(Locale.US)) {
                "day", "date", "by date", "daily" -> DAY
                "week", "weekly" -> WEEK
                "month_year", "month", "monthly", "by month & year" -> MONTH
                "highway", "project" -> HIGHWAY
                "activity" -> ACTIVITY
                else -> NONE
            }
        }
    }
}

data class GalleryMediaGroup(
    val key: String,
    val title: String,
    val items: List<PhotoRecordEntity>
)

private val VALID_TIMESTAMP_MIN_MS = 946_684_800_000L // Jan 1, 2000

fun groupGalleryMedia(
    items: List<PhotoRecordEntity>,
    groupMode: GalleryGroupMode,
    nowMs: Long = System.currentTimeMillis(),
    locale: Locale = Locale.US
): List<GalleryMediaGroup> {
    if (items.isEmpty()) return emptyList()

    return when (groupMode) {
        GalleryGroupMode.NONE -> listOf(
            GalleryMediaGroup(
                key = "all",
                title = "All Media",
                items = items
            )
        )
        GalleryGroupMode.DAY -> groupByDay(items, nowMs, locale)
        GalleryGroupMode.WEEK -> groupByWeek(items, nowMs, locale)
        GalleryGroupMode.MONTH -> groupByMonth(items, locale)
        GalleryGroupMode.HIGHWAY -> items
            .groupBy { it.cleanHighwayId().ifBlank { "Unassigned Highway" } }
            .entries
            .map { (title, list) ->
                GalleryMediaGroup(key = "hw_$title", title = title, items = list)
            }
        GalleryGroupMode.ACTIVITY -> items
            .groupBy { it.displayActivityWithSub().ifBlank { "General Capture" } }
            .entries
            .map { (title, list) ->
                GalleryMediaGroup(key = "act_$title", title = title, items = list)
            }
    }
}

private fun groupByDay(
    items: List<PhotoRecordEntity>,
    nowMs: Long,
    locale: Locale
): List<GalleryMediaGroup> {
    val todayCal = Calendar.getInstance(locale).apply { timeInMillis = nowMs }
    val yesterdayCal = Calendar.getInstance(locale).apply {
        timeInMillis = nowMs
        add(Calendar.DAY_OF_YEAR, -1)
    }
    val keyFmt = SimpleDateFormat("yyyy-MM-dd", locale)
    val labelFmt = SimpleDateFormat("EEE, dd MMM yyyy", locale)

    val buckets = linkedMapOf<String, Pair<String, MutableList<PhotoRecordEntity>>>()
    val cal = Calendar.getInstance(locale)

    for (item in items) {
        val ts = item.timestamp
        if (ts < VALID_TIMESTAMP_MIN_MS) {
            val pair = buckets.getOrPut("undated") { "Undated" to mutableListOf() }
            pair.second += item
            continue
        }
        cal.timeInMillis = ts
        val key = keyFmt.format(Date(ts))
        val label = when {
            isSameDay(cal, todayCal) -> "Today"
            isSameDay(cal, yesterdayCal) -> "Yesterday"
            else -> labelFmt.format(Date(ts))
        }
        val pair = buckets.getOrPut(key) { label to mutableListOf() }
        pair.second += item
    }

    return buckets.entries.map { (key, value) ->
        GalleryMediaGroup(key = "day_$key", title = value.first, items = value.second)
    }
}

private fun groupByWeek(
    items: List<PhotoRecordEntity>,
    nowMs: Long,
    locale: Locale
): List<GalleryMediaGroup> {
    val nowStart = weekStartMillis(nowMs, locale)
    val lastWeekStart = Calendar.getInstance(locale).apply {
        timeInMillis = nowStart
        add(Calendar.WEEK_OF_YEAR, -1)
    }.timeInMillis

    val rangeSameMonthFmt = SimpleDateFormat("dd MMM", locale)
    val rangeWithYearFmt = SimpleDateFormat("dd MMM yyyy", locale)
    val keyFmt = SimpleDateFormat("yyyy-MM-dd", locale)

    val buckets = linkedMapOf<String, Pair<String, MutableList<PhotoRecordEntity>>>()

    for (item in items) {
        val ts = item.timestamp
        if (ts < VALID_TIMESTAMP_MIN_MS) {
            val pair = buckets.getOrPut("undated") { "Undated" to mutableListOf() }
            pair.second += item
            continue
        }
        val startMs = weekStartMillis(ts, locale)
        val endMs = Calendar.getInstance(locale).apply {
            timeInMillis = startMs
            add(Calendar.DAY_OF_YEAR, 6)
        }.timeInMillis
        val key = keyFmt.format(Date(startMs))
        val rangeText = "${rangeSameMonthFmt.format(Date(startMs))} – ${rangeWithYearFmt.format(Date(endMs))}"
        val label = when (startMs) {
            nowStart -> "This Week ($rangeText)"
            lastWeekStart -> "Last Week ($rangeText)"
            else -> "Week of $rangeText"
        }
        val pair = buckets.getOrPut(key) { label to mutableListOf() }
        pair.second += item
    }

    return buckets.entries.map { (key, value) ->
        GalleryMediaGroup(key = "week_$key", title = value.first, items = value.second)
    }
}

private fun groupByMonth(
    items: List<PhotoRecordEntity>,
    locale: Locale
): List<GalleryMediaGroup> {
    val keyFmt = SimpleDateFormat("yyyy-MM", locale)
    val labelFmt = SimpleDateFormat("MMMM yyyy", locale)
    val buckets = linkedMapOf<String, Pair<String, MutableList<PhotoRecordEntity>>>()

    for (item in items) {
        val ts = item.timestamp
        if (ts < VALID_TIMESTAMP_MIN_MS) {
            val pair = buckets.getOrPut("undated") { "Undated" to mutableListOf() }
            pair.second += item
            continue
        }
        val key = keyFmt.format(Date(ts))
        val label = labelFmt.format(Date(ts))
        val pair = buckets.getOrPut(key) { label to mutableListOf() }
        pair.second += item
    }

    return buckets.entries.map { (key, value) ->
        GalleryMediaGroup(key = "month_$key", title = value.first, items = value.second)
    }
}

private fun isSameDay(a: Calendar, b: Calendar): Boolean {
    return a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
        a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
}

private fun weekStartMillis(timestampMs: Long, locale: Locale): Long {
    val cal = Calendar.getInstance(locale).apply {
        timeInMillis = timestampMs
        firstDayOfWeek = Calendar.MONDAY
        set(Calendar.DAY_OF_WEEK, Calendar.MONDAY)
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    return cal.timeInMillis
}

fun areAllGroupItemsSelected(group: GalleryMediaGroup, selectedIds: Collection<Long>): Boolean {
    if (group.items.isEmpty()) return false
    val selectedSet = selectedIds.toHashSet()
    return group.items.all { it.id in selectedSet }
}

fun areSomeGroupItemsSelected(group: GalleryMediaGroup, selectedIds: Collection<Long>): Boolean {
    if (group.items.isEmpty()) return false
    val selectedSet = selectedIds.toHashSet()
    val count = group.items.count { it.id in selectedSet }
    return count in 1 until group.items.size
}

fun toggleGroupSelection(group: GalleryMediaGroup, selectedIds: MutableList<Long>) {
    if (group.items.isEmpty()) return
    val groupIdSet = group.items.mapTo(HashSet()) { it.id }
    val allSelected = group.items.all { it.id in selectedIds }
    if (allSelected) {
        selectedIds.removeAll(groupIdSet)
    } else {
        val currentSet = selectedIds.toHashSet()
        for (item in group.items) {
            if (currentSet.add(item.id)) {
                selectedIds.add(item.id)
            }
        }
    }
}
