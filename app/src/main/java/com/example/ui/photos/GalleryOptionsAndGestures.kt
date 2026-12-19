package com.example.ui.photos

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.ui.theme.CtecsTheme
import kotlin.math.hypot

/**
 * Deliberate two-finger tap gesture detector that leaves single-finger scrolling,
 * single-tap previews, and long-press selection completely untouched.
 */
fun Modifier.detectTwoFingerTap(onTwoFingerTap: () -> Unit): Modifier = pointerInput(onTwoFingerTap) {
    val maxSlopPx = 28f
    val maxDurationMs = 450L
    awaitPointerEventScope {
        while (true) {
            val downEvent = awaitPointerEvent(PointerEventPass.Initial)
            val pressed = downEvent.changes.filter { it.pressed }
            if (pressed.size == 2) {
                val p1Id = pressed[0].id
                val p2Id = pressed[1].id
                val p1Start = pressed[0].position
                val p2Start = pressed[1].position
                val startTime = System.currentTimeMillis()
                var movedTooFar = false
                var extraFingerDetected = false

                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val active = event.changes.filter { it.pressed }
                    if (active.size > 2) {
                        extraFingerDetected = true
                        break
                    }
                    for (change in event.changes) {
                        if (change.id == p1Id) {
                            if (hypot(change.position.x - p1Start.x, change.position.y - p1Start.y) > maxSlopPx) {
                                movedTooFar = true
                            }
                        } else if (change.id == p2Id) {
                            if (hypot(change.position.x - p2Start.x, change.position.y - p2Start.y) > maxSlopPx) {
                                movedTooFar = true
                            }
                        }
                    }
                    if (movedTooFar || System.currentTimeMillis() - startTime > maxDurationMs) {
                        break
                    }
                    if (active.isEmpty()) {
                        if (!movedTooFar && !extraFingerDetected) {
                            onTwoFingerTap()
                        }
                        break
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GalleryOptionsSheet(
    displayMode: GalleryDisplayMode,
    groupMode: GalleryGroupMode,
    sortOption: String,
    dateFilter: GalleryDateFilter,
    isSelectionMode: Boolean,
    onSelectDisplayMode: (GalleryDisplayMode) -> Unit,
    onSelectGroupMode: (GalleryGroupMode) -> Unit,
    onSelectSortOption: (String) -> Unit,
    onOpenDateFilter: () -> Unit,
    onResetDateFilter: () -> Unit,
    onEnterSelectionMode: () -> Unit,
    onSelectAllVisible: () -> Unit,
    onDismiss: () -> Unit
) {
    val c = CtecsTheme.colors
    val sortOptions = listOf(
        "NEWEST_FIRST" to "Newest",
        "OLDEST_FIRST" to "Oldest",
        "NAME_ASC" to "Name A–Z",
        "SIZE_DESC" to "Largest",
        "RES_DESC" to "Highest Res"
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f))
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.BottomCenter
        ) {
            Surface(
                shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
                color = Color(0xFF141821),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = false) {}
                    .testTag("gallery_options_sheet")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Gallery Options",
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp
                        )
                        IconButton(onClick = onDismiss) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close options",
                                tint = Color(0xFF94A3B8)
                            )
                        }
                    }

                    // 1. Display Mode
                    Text(
                        text = "View Mode",
                        color = Color(0xFF94A3B8),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OptionTileButton(
                            icon = Icons.Default.GridView,
                            label = "Grid",
                            selected = displayMode == GalleryDisplayMode.BIG_THUMBNAILS,
                            accent = c.accent,
                            onClick = { onSelectDisplayMode(GalleryDisplayMode.BIG_THUMBNAILS) },
                            modifier = Modifier.weight(1f).testTag("sheet_view_big")
                        )
                        OptionTileButton(
                            icon = Icons.Default.Apps,
                            label = "Compact",
                            selected = displayMode == GalleryDisplayMode.MEDIUM_THUMBNAILS,
                            accent = c.accent,
                            onClick = { onSelectDisplayMode(GalleryDisplayMode.MEDIUM_THUMBNAILS) },
                            modifier = Modifier.weight(1f).testTag("sheet_view_medium")
                        )
                        OptionTileButton(
                            icon = Icons.Default.FormatListBulleted,
                            label = "List",
                            selected = displayMode == GalleryDisplayMode.DETAILS,
                            accent = c.accent,
                            onClick = { onSelectDisplayMode(GalleryDisplayMode.DETAILS) },
                            modifier = Modifier.weight(1f).testTag("sheet_view_details")
                        )
                    }

                    HorizontalDivider(color = Color(0xFF1F2633))

                    // 1b. Date Filter entry row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Date Filter",
                            color = Color(0xFF94A3B8),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (dateFilter.isActive) {
                            TextButton(
                                onClick = onResetDateFilter,
                                modifier = Modifier.testTag("sheet_date_filter_reset")
                            ) {
                                Text(
                                    text = "All Time",
                                    color = c.accent,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (dateFilter.isActive) c.accent.copy(alpha = 0.16f) else Color(0xFF1D2330),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .then(
                                if (dateFilter.isActive) {
                                    Modifier.border(1.dp, c.accent, RoundedCornerShape(12.dp))
                                } else {
                                    Modifier
                                }
                            )
                            .clickable {
                                onDismiss()
                                onOpenDateFilter()
                            }
                            .testTag("sheet_open_date_filter")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CalendarMonth,
                                    contentDescription = "Date Filter",
                                    tint = if (dateFilter.isActive) c.accent else Color(0xFFCBD5E1),
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = dateFilter.displayLabel(),
                                    color = Color.White,
                                    fontSize = 12.5.sp,
                                    fontWeight = if (dateFilter.isActive) FontWeight.SemiBold else FontWeight.Medium
                                )
                            }
                            Icon(
                                imageVector = Icons.Default.ChevronRight,
                                contentDescription = null,
                                tint = Color(0xFF94A3B8),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    HorizontalDivider(color = Color(0xFF1F2633))

                    // 2. Bulk Date & Category Grouping
                    Text(
                        text = "Group By",
                        color = Color(0xFF94A3B8),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        GalleryGroupMode.entries.forEach { mode ->
                            OptionPillChip(
                                label = mode.label,
                                selected = groupMode == mode,
                                accent = c.accent,
                                onClick = { onSelectGroupMode(mode) },
                                modifier = Modifier.testTag("sheet_group_${mode.name.lowercase()}")
                            )
                        }
                    }

                    HorizontalDivider(color = Color(0xFF1F2633))

                    // 3. Sort
                    Text(
                        text = "Sort",
                        color = Color(0xFF94A3B8),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        sortOptions.forEach { (code, label) ->
                            val isSelected = sortOption == code ||
                                (code == "NEWEST_FIRST" && sortOption.equals("Newest first", ignoreCase = true))
                            OptionPillChip(
                                label = label,
                                selected = isSelected,
                                accent = c.accent,
                                onClick = { onSelectSortOption(code) },
                                modifier = Modifier.testTag("sheet_sort_${code.lowercase()}")
                            )
                        }
                    }

                    HorizontalDivider(color = Color(0xFF1F2633))

                    // 4. Selection Tools
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OptionTileButton(
                            icon = Icons.Default.Checklist,
                            label = if (isSelectionMode) "Select All" else "Select Items",
                            selected = isSelectionMode,
                            accent = c.accent,
                            onClick = {
                                if (isSelectionMode) onSelectAllVisible() else onEnterSelectionMode()
                                onDismiss()
                            },
                            modifier = Modifier.weight(1f).testTag("sheet_select_action")
                        )
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                }
            }
        }
    }
}

@Composable
private fun OptionTileButton(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (selected) accent.copy(alpha = 0.2f) else Color(0xFF1D2330),
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(12.dp))
            .then(if (selected) Modifier.border(1.dp, accent, RoundedCornerShape(12.dp)) else Modifier)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) accent else Color(0xFFCBD5E1),
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                color = if (selected) Color.White else Color(0xFFCBD5E1),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun OptionPillChip(
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = if (selected) accent.copy(alpha = 0.22f) else Color(0xFF1D2330),
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(20.dp))
            .then(if (selected) Modifier.border(1.dp, accent, RoundedCornerShape(20.dp)) else Modifier)
            .clickable(onClick = onClick)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = if (selected) Color.White else Color(0xFFCBD5E1),
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
            )
        }
    }
}
