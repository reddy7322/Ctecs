package com.example.ui.photos

import android.app.DatePickerDialog
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.ui.theme.CtecsTheme
import java.text.DateFormatSymbols
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Dark glass-inspired Gallery Date Filter sheet with:
 * - Quick presets (All Time, Today, Yesterday, Last 7 Days, This Week, Last 30 Days, This Month, Last 3 Months, This Year)
 * - Advanced selectors (Daily, Weekly, Monthly, Yearly, Custom Range) using native Android DatePickerDialog
 * - Apply & Reset buttons with instant All Time recovery
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GalleryDateFilterSheet(
    currentFilter: GalleryDateFilter,
    matchingCountProvider: (GalleryDateFilter) -> Int,
    onApply: (GalleryDateFilter) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val c = CtecsTheme.colors
    val timeZone = remember { TimeZone.getDefault() }
    val locale = Locale.US
    val nowCal = remember { Calendar.getInstance(timeZone, locale) }

    var draftKind by remember(currentFilter) { mutableStateOf(currentFilter.kind) }
    var draftStartMs by remember(currentFilter) {
        mutableStateOf(currentFilter.startDateMs ?: nowCal.timeInMillis)
    }
    var draftEndMs by remember(currentFilter) {
        mutableStateOf(currentFilter.endDateMs ?: currentFilter.startDateMs ?: nowCal.timeInMillis)
    }
    var draftYear by remember(currentFilter) {
        mutableIntStateOf(currentFilter.year ?: nowCal.get(Calendar.YEAR))
    }
    var draftMonth by remember(currentFilter) {
        mutableIntStateOf(currentFilter.monthZeroBased ?: nowCal.get(Calendar.MONTH))
    }

    val draftFilter = remember(draftKind, draftStartMs, draftEndMs, draftYear, draftMonth) {
        when (draftKind) {
            GalleryDateFilterKind.CUSTOM_DAY,
            GalleryDateFilterKind.CUSTOM_WEEK -> GalleryDateFilter(
                kind = draftKind,
                startDateMs = draftStartMs
            )
            GalleryDateFilterKind.CUSTOM_MONTH -> GalleryDateFilter(
                kind = draftKind,
                year = draftYear,
                monthZeroBased = draftMonth
            )
            GalleryDateFilterKind.CUSTOM_YEAR -> GalleryDateFilter(
                kind = draftKind,
                year = draftYear
            )
            GalleryDateFilterKind.CUSTOM_RANGE -> GalleryDateFilter(
                kind = draftKind,
                startDateMs = minOf(draftStartMs, draftEndMs),
                endDateMs = maxOf(draftStartMs, draftEndMs)
            )
            else -> GalleryDateFilter(kind = draftKind)
        }
    }

    val previewCount = remember(draftFilter) { matchingCountProvider(draftFilter) }
    val dayFmt = remember { SimpleDateFormat("dd MMM yyyy", locale).apply { this.timeZone = timeZone } }
    val monthNames = remember { DateFormatSymbols(locale).shortMonths }

    val openNativeDatePicker: (Long, (Long) -> Unit) -> Unit = { initialMs, onPicked ->
        val cal = Calendar.getInstance(timeZone, locale).apply { timeInMillis = initialMs }
        DatePickerDialog(
            context,
            { _, pickedYear, pickedMonth, pickedDay ->
                onPicked(
                    GalleryDateFilter.localDateToStartMillis(
                        year = pickedYear,
                        monthZeroBased = pickedMonth,
                        dayOfMonth = pickedDay,
                        timeZone = timeZone,
                        locale = locale
                    )
                )
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.6f))
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.BottomCenter
        ) {
            Surface(
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                color = Color(0xFF111620),
                border = BorderStroke(1.dp, Color(0x28FFFFFF)),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 680.dp)
                    .clickable(enabled = false) {}
                    .testTag("gallery_date_filter_sheet")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Header
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "Date Filter",
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.5.sp
                            )
                            Text(
                                text = "$previewCount matching items",
                                color = if (draftFilter.isActive) c.accent else Color(0xFF94A3B8),
                                fontSize = 11.5.sp,
                                modifier = Modifier.testTag("date_filter_preview_count")
                            )
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.testTag("date_filter_close_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close date filter",
                                tint = Color(0xFF94A3B8),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    // Quick Filters
                    Text(
                        text = "Quick Filters",
                        color = Color(0xFF94A3B8),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        GalleryDateFilterKind.QUICK_PRESETS.forEach { preset ->
                            DateFilterChip(
                                label = preset.label,
                                selected = draftKind == preset,
                                accent = c.accent,
                                onClick = { draftKind = preset },
                                modifier = Modifier.testTag("date_filter_${preset.storageKey.lowercase()}")
                            )
                        }
                    }

                    HorizontalDivider(color = Color(0xFF1F2633))

                    // Advanced Filters
                    Text(
                        text = "Advanced",
                        color = Color(0xFF94A3B8),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        GalleryDateFilterKind.ADVANCED_MODES.forEach { mode ->
                            DateFilterChip(
                                label = mode.label,
                                selected = draftKind == mode,
                                accent = c.accent,
                                onClick = { draftKind = mode },
                                modifier = Modifier.testTag("date_filter_${mode.storageKey.lowercase()}")
                            )
                        }
                    }

                    // Dynamic Advanced Controls
                    AnimatedVisibility(
                        visible = !draftKind.isQuickPreset,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color(0xFF181F2C),
                            border = BorderStroke(1.dp, Color(0x1EFFFFFF)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                when (draftKind) {
                                    GalleryDateFilterKind.CUSTOM_DAY -> {
                                        DatePickerRowButton(
                                            label = "Day",
                                            value = dayFmt.format(Date(draftStartMs)),
                                            accent = c.accent,
                                            onClick = {
                                                openNativeDatePicker(draftStartMs) { draftStartMs = it }
                                            },
                                            modifier = Modifier.testTag("date_filter_pick_day")
                                        )
                                    }

                                    GalleryDateFilterKind.CUSTOM_WEEK -> {
                                        val weekStart = GalleryDateFilter.startOfWeekMondayMillis(
                                            draftStartMs, timeZone, locale
                                        )
                                        val weekEnd = Calendar.getInstance(timeZone, locale).apply {
                                            timeInMillis = weekStart
                                            add(Calendar.DAY_OF_YEAR, 6)
                                        }.timeInMillis
                                        DatePickerRowButton(
                                            label = "Week of",
                                            value = "${dayFmt.format(Date(weekStart))} – ${dayFmt.format(Date(weekEnd))}",
                                            accent = c.accent,
                                            onClick = {
                                                openNativeDatePicker(draftStartMs) { draftStartMs = it }
                                            },
                                            modifier = Modifier.testTag("date_filter_pick_week")
                                        )
                                    }

                                    GalleryDateFilterKind.CUSTOM_MONTH -> {
                                        YearStepperRow(
                                            year = draftYear,
                                            onPrev = { draftYear -= 1 },
                                            onNext = { draftYear += 1 }
                                        )
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            (0..11).forEach { m ->
                                                DateFilterChip(
                                                    label = monthNames[m],
                                                    selected = draftMonth == m,
                                                    accent = c.accent,
                                                    onClick = { draftMonth = m },
                                                    modifier = Modifier.testTag("date_filter_month_$m")
                                                )
                                            }
                                        }
                                    }

                                    GalleryDateFilterKind.CUSTOM_YEAR -> {
                                        YearStepperRow(
                                            year = draftYear,
                                            onPrev = { draftYear -= 1 },
                                            onNext = { draftYear += 1 }
                                        )
                                    }

                                    GalleryDateFilterKind.CUSTOM_RANGE -> {
                                        DatePickerRowButton(
                                            label = "From Date",
                                            value = dayFmt.format(Date(draftStartMs)),
                                            accent = c.accent,
                                            onClick = {
                                                openNativeDatePicker(draftStartMs) { picked ->
                                                    draftStartMs = picked
                                                    if (draftEndMs < picked) draftEndMs = picked
                                                }
                                            },
                                            modifier = Modifier.testTag("date_filter_from_date")
                                        )
                                        DatePickerRowButton(
                                            label = "To Date",
                                            value = dayFmt.format(Date(draftEndMs)),
                                            accent = c.accent,
                                            onClick = {
                                                openNativeDatePicker(draftEndMs) { picked ->
                                                    draftEndMs = picked
                                                    if (picked < draftStartMs) draftStartMs = picked
                                                }
                                            },
                                            modifier = Modifier.testTag("date_filter_to_date")
                                        )
                                    }

                                    else -> Unit
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(2.dp))

                    // Action row: Reset & Apply
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = {
                                onReset()
                                onDismiss()
                            },
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, Color(0x33FFFFFF)),
                            modifier = Modifier
                                .weight(0.9f)
                                .heightIn(min = 48.dp)
                                .testTag("date_filter_reset_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.RestartAlt,
                                contentDescription = "Reset to All Time",
                                tint = Color(0xFFCBD5E1),
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Reset",
                                color = Color(0xFFCBD5E1),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }

                        Button(
                            onClick = {
                                onApply(draftFilter)
                                onDismiss()
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = c.accent,
                                contentColor = Color.White
                            ),
                            modifier = Modifier
                                .weight(1.2f)
                                .heightIn(min = 48.dp)
                                .testTag("date_filter_apply_button")
                        ) {
                            Text(
                                text = "Apply ($previewCount)",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))
                }
            }
        }
    }
}

@Composable
private fun DateFilterChip(
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (selected) accent.copy(alpha = 0.22f) else Color(0xFF1A202D),
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) accent else Color(0x16FFFFFF)
        ),
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = if (selected) Color.White else Color(0xFFCBD5E1),
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun DatePickerRowButton(
    label: String,
    value: String,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color(0xFF111620),
        border = BorderStroke(1.dp, Color(0x1EFFFFFF)),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    color = Color(0xFF94A3B8),
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = value,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Icon(
                imageVector = Icons.Default.CalendarMonth,
                contentDescription = "Select $label",
                tint = accent,
                modifier = Modifier.size(19.dp)
            )
        }
    }
}

@Composable
private fun YearStepperRow(
    year: Int,
    onPrev: () -> Unit,
    onNext: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(
            onClick = onPrev,
            modifier = Modifier.testTag("date_filter_year_prev")
        ) {
            Icon(
                imageVector = Icons.Default.ChevronLeft,
                contentDescription = "Previous Year",
                tint = Color(0xFFCBD5E1)
            )
        }
        Text(
            text = year.toString(),
            color = Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold
        )
        IconButton(
            onClick = onNext,
            modifier = Modifier.testTag("date_filter_year_next")
        ) {
            Icon(
                imageVector = Icons.Default.ChevronRight,
                contentDescription = "Next Year",
                tint = Color(0xFFCBD5E1)
            )
        }
    }
}
