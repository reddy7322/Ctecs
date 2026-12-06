package com.example.ui.update

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stars
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.BuildConfig
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.SmartFadeDivider
import com.example.ui.theme.rememberDialogColors
import com.example.update.AppReleaseInfo
import com.example.update.AppUpdateManager
import com.example.update.ReleaseChangeCategory
import com.example.update.StableReleaseNoteEntry
import com.example.update.WhatsNewFeature
import com.example.update.WhatsNewManager

@Composable
fun UpdateAvailableDialog(
    releaseInfo: AppReleaseInfo,
    isDownloading: Boolean,
    downloadProgress: Float,
    onDownloadAndInstall: () -> Unit,
    onDismiss: () -> Unit
) {
    val dialogColors = rememberDialogColors()
    val c = CtecsTheme.colors
    val isBetaUpdate = releaseInfo.isBeta || releaseInfo.channel.equals("beta", ignoreCase = true)
    val accentColor = if (isBetaUpdate) c.warning else c.accent
    val formattedDate = remember(releaseInfo.publishedAt) {
        AppUpdateManager.formatReleaseDate(releaseInfo.publishedAt)
    }

    AlertDialog(
        onDismissRequest = { if (!isDownloading) onDismiss() },
        shape = dialogColors.shape,
        containerColor = dialogColors.containerColor,
        tonalElevation = 0.dp,
        icon = {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(accentColor.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.SystemUpdate,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(26.dp)
                )
            }
        },
        title = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = if (isBetaUpdate) "Beta Update Available" else "Update Available",
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        color = dialogColors.titleColor
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = accentColor.copy(alpha = 0.15f)
                    ) {
                        Text(
                            text = if (isBetaUpdate) "BETA" else "STABLE",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Black,
                            color = accentColor,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = dialogColors.surfaceColor
                    ) {
                        Text(
                            text = "Current: v${BuildConfig.VERSION_NAME}",
                            fontSize = 11.sp,
                            color = dialogColors.textSecondaryColor,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                    Text("→", color = dialogColors.textSecondaryColor, fontSize = 12.sp)
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = accentColor
                    ) {
                        Text(
                            text = "New: ${releaseInfo.tagName}",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                        )
                    }
                }
                if (formattedDate.isNotBlank()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Released $formattedDate",
                        fontSize = 11.sp,
                        color = dialogColors.textSecondaryColor
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (releaseInfo.apkSize > 0) {
                    val sizeMb = releaseInfo.apkSize / (1024.0 * 1024.0)
                    Text(
                        text = "Download Size: %.1f MB".format(sizeMb),
                        fontSize = 12.sp,
                        color = dialogColors.textSecondaryColor
                    )
                }

                // Borderless tonal release notes panel
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = dialogColors.surfaceColor,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = "Release Notes",
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = accentColor
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = releaseInfo.releaseNotes.trim(),
                            fontSize = 12.sp,
                            color = dialogColors.textColor,
                            lineHeight = 16.sp
                        )
                    }
                }

                if (isDownloading) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Downloading update APK...",
                                fontSize = 12.sp,
                                color = accentColor
                            )
                            Text(
                                text = "${(downloadProgress * 100).toInt()}%",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = dialogColors.titleColor
                            )
                        }
                        LinearProgressIndicator(
                            progress = { downloadProgress },
                            color = accentColor,
                            trackColor = dialogColors.surfaceColor,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(CircleShape)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDownloadAndInstall,
                enabled = !isDownloading && releaseInfo.apkDownloadUrl != null,
                elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp),
                colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = Color.White),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.testTag("install_update_button")
            ) {
                Icon(imageVector = Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (isDownloading) "Downloading..." else "Download & Install")
            }
        },
        dismissButton = {
            if (!isDownloading) {
                TextButton(onClick = onDismiss) {
                    Text("Later", color = dialogColors.textSecondaryColor)
                }
            }
        }
    )
}

@Composable
fun WhatsNewDialog(
    versionName: String,
    features: List<WhatsNewFeature> = emptyList(),
    releaseEntry: StableReleaseNoteEntry? = null,
    isLoading: Boolean = false,
    unavailableMessage: String? = null,
    onRefresh: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val dialogColors = rememberDialogColors()
    val c = CtecsTheme.colors

    val displayVersion = releaseEntry?.versionName?.ifBlank { versionName } ?: versionName
    val displayDate = releaseEntry?.formattedDate.orEmpty()

    val newFeatures = remember(releaseEntry, features) {
        releaseEntry?.newFeatures ?: features.filter {
            it.category.equals(ReleaseChangeCategory.NEW_FEATURES.key, ignoreCase = true) ||
                (!it.category.equals(ReleaseChangeCategory.IMPROVEMENTS.key, ignoreCase = true) &&
                    !it.category.equals(ReleaseChangeCategory.BUG_FIXES.key, ignoreCase = true))
        }
    }
    val improvements = remember(releaseEntry, features) {
        releaseEntry?.improvements ?: features.filter {
            it.category.equals(ReleaseChangeCategory.IMPROVEMENTS.key, ignoreCase = true)
        }
    }
    val bugFixes = remember(releaseEntry, features) {
        releaseEntry?.bugFixes ?: features.filter {
            it.category.equals(ReleaseChangeCategory.BUG_FIXES.key, ignoreCase = true)
        }
    }
    val hasCategorizedItems = newFeatures.isNotEmpty() || improvements.isNotEmpty() || bugFixes.isNotEmpty()
    val hasRawFallbackText = !hasCategorizedItems && !releaseEntry?.rawNotes.isNullOrBlank()

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = dialogColors.shape,
        containerColor = dialogColors.containerColor,
        tonalElevation = 0.dp,
        modifier = Modifier.testTag("whats_new_dialog"),
        icon = {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(c.accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.NewReleases,
                    contentDescription = null,
                    tint = c.accent,
                    modifier = Modifier.size(26.dp)
                )
            }
        },
        title = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "What's New in CTECS",
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    color = dialogColors.titleColor
                )
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = c.accent.copy(alpha = 0.14f)
                    ) {
                        Text(
                            text = "v$displayVersion",
                            fontSize = 11.5.sp,
                            color = c.accent,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                                .testTag("whats_new_version_badge")
                        )
                    }
                    if (displayDate.isNotBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.CalendarToday,
                                contentDescription = null,
                                tint = dialogColors.textSecondaryColor,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = displayDate,
                                fontSize = 11.5.sp,
                                color = dialogColors.textSecondaryColor,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.testTag("whats_new_release_date")
                            )
                        }
                    }
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (isLoading && !hasCategorizedItems && !hasRawFallbackText) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(dialogColors.surfaceColor)
                            .padding(14.dp)
                            .testTag("whats_new_loading_state"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = c.accent
                        )
                        Text(
                            text = "Fetching official release notes...",
                            fontSize = 12.5.sp,
                            color = dialogColors.textSecondaryColor
                        )
                    }
                } else if (hasCategorizedItems) {
                    if (newFeatures.isNotEmpty()) {
                        DynamicReleaseCategoryBlock(
                            categoryTitle = "New Features",
                            items = newFeatures,
                            icon = Icons.Default.Stars,
                            accentColor = c.accent,
                            surfaceColor = dialogColors.surfaceColor,
                            titleColor = dialogColors.titleColor,
                            textSecondaryColor = dialogColors.textSecondaryColor,
                            sectionTag = "whats_new_section_features"
                        )
                    }
                    if (improvements.isNotEmpty()) {
                        DynamicReleaseCategoryBlock(
                            categoryTitle = "Improvements",
                            items = improvements,
                            icon = Icons.AutoMirrored.Filled.TrendingUp,
                            accentColor = c.accentSecondary,
                            surfaceColor = dialogColors.surfaceColor,
                            titleColor = dialogColors.titleColor,
                            textSecondaryColor = dialogColors.textSecondaryColor,
                            sectionTag = "whats_new_section_improvements"
                        )
                    }
                    if (bugFixes.isNotEmpty()) {
                        DynamicReleaseCategoryBlock(
                            categoryTitle = "Bug Fixes",
                            items = bugFixes,
                            icon = Icons.Default.Build,
                            accentColor = c.success,
                            surfaceColor = dialogColors.surfaceColor,
                            titleColor = dialogColors.titleColor,
                            textSecondaryColor = dialogColors.textSecondaryColor,
                            sectionTag = "whats_new_section_bug_fixes"
                        )
                    }
                } else if (hasRawFallbackText) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = dialogColors.surfaceColor,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = releaseEntry?.rawNotes.orEmpty().trim(),
                            fontSize = 12.5.sp,
                            color = dialogColors.textColor,
                            lineHeight = 18.sp,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = dialogColors.surfaceColor,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("whats_new_unavailable_fallback")
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ErrorOutline,
                                    contentDescription = null,
                                    tint = dialogColors.textSecondaryColor,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "Release Notes Unavailable",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = dialogColors.titleColor
                                )
                            }
                            Text(
                                text = unavailableMessage
                                    ?: WhatsNewManager.UNAVAILABLE_NOTES_FALLBACK_MESSAGE,
                                fontSize = 12.sp,
                                color = dialogColors.textSecondaryColor,
                                lineHeight = 17.sp
                            )
                            if (onRefresh != null) {
                                TextButton(
                                    onClick = onRefresh,
                                    modifier = Modifier.testTag("whats_new_retry_btn")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Retry", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = c.accent,
                    contentColor = c.onAccent
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("whats_new_got_it_button")
            ) {
                Icon(imageVector = Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Got It", fontWeight = FontWeight.Bold)
            }
        }
    )
}

@Composable
fun ReleaseHistoryDialog(
    history: List<StableReleaseNoteEntry>,
    isLoading: Boolean,
    errorMessage: String?,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit
) {
    val c = CtecsTheme.colors
    val dialogColors = rememberDialogColors()
    var expandedVersions by remember(history) {
        mutableStateOf(
            history.firstOrNull()?.versionName?.let { setOf(it) } ?: emptySet()
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = dialogColors.containerColor,
            tonalElevation = 0.dp,
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 20.dp)
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .heightIn(max = 620.dp)
                .testTag("release_history_dialog")
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 18.dp, end = 8.dp, top = 14.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(c.accent.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.History,
                                contentDescription = null,
                                tint = c.accent,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Column {
                            Text(
                                text = "What's New & Change Log",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = dialogColors.titleColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Stable Releases",
                                fontSize = 11.5.sp,
                                color = dialogColors.textSecondaryColor
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (isLoading) {
                            CircularProgressIndicator(
                                modifier = Modifier
                                    .padding(horizontal = 10.dp)
                                    .size(18.dp),
                                strokeWidth = 2.dp,
                                color = c.accent
                            )
                        } else {
                            IconButton(
                                onClick = onRefresh,
                                modifier = Modifier.testTag("release_history_refresh_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = "Refresh release notes",
                                    tint = c.accent,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.testTag("release_history_close_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close",
                                tint = dialogColors.textSecondaryColor,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                }

                SmartFadeDivider(color = c.subtleSeparator)

                // Body
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                        .testTag("release_history_list"),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (history.isEmpty() && isLoading) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(dialogColors.surfaceColor)
                                .padding(16.dp)
                                .testTag("release_history_loading_state"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = c.accent
                            )
                            Text(
                                text = "Fetching latest stable release notes...",
                                fontSize = 13.sp,
                                color = dialogColors.textSecondaryColor
                            )
                        }
                    } else if (history.isEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = dialogColors.surfaceColor,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("release_history_unavailable_fallback")
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ErrorOutline,
                                        contentDescription = null,
                                        tint = dialogColors.textSecondaryColor,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = "Release Notes Unavailable",
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = dialogColors.titleColor
                                    )
                                }
                                Text(
                                    text = errorMessage
                                        ?: WhatsNewManager.UNAVAILABLE_NOTES_FALLBACK_MESSAGE,
                                    fontSize = 12.sp,
                                    color = dialogColors.textSecondaryColor,
                                    lineHeight = 17.sp
                                )
                                Button(
                                    onClick = onRefresh,
                                    shape = RoundedCornerShape(10.dp),
                                    elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = c.accent,
                                        contentColor = c.onAccent
                                    ),
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 38.dp)
                                        .testTag("release_history_retry_btn")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Retry", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    } else {
                        history.forEachIndexed { index, entry ->
                            val isExpanded = entry.versionName in expandedVersions
                            val isInstalled = AppUpdateManager.versionsMatch(
                                entry.versionName,
                                BuildConfig.VERSION_NAME
                            )
                            val isLatest = index == 0

                            VersionReleaseHistoryCard(
                                entry = entry,
                                isInstalled = isInstalled,
                                isLatest = isLatest,
                                isExpanded = isExpanded,
                                onToggleExpand = {
                                    expandedVersions = if (isExpanded) {
                                        expandedVersions - entry.versionName
                                    } else {
                                        expandedVersions + entry.versionName
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VersionReleaseHistoryCard(
    entry: StableReleaseNoteEntry,
    isInstalled: Boolean,
    isLatest: Boolean,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit
) {
    val c = CtecsTheme.colors
    val dialogColors = rememberDialogColors()

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = dialogColors.surfaceColor,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("release_history_item_${entry.versionName}")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "v${entry.versionName}",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            color = dialogColors.titleColor
                        )
                        if (isInstalled) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = c.success.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = "CURRENT",
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = c.success,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        } else if (isLatest) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = c.accent.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = "LATEST",
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = c.accent,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }

                    val dateText = entry.formattedDate.ifBlank { "Release date unavailable" }
                    Text(
                        text = dateText,
                        fontSize = 11.5.sp,
                        color = dialogColors.textSecondaryColor
                    )
                }

                Icon(
                    imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (isExpanded) "Collapse" else "Expand",
                    tint = dialogColors.textSecondaryColor,
                    modifier = Modifier.size(20.dp)
                )
            }

            AnimatedVisibility(visible = isExpanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SmartFadeDivider(color = c.subtleSeparator)

                    if (entry.releaseName.isNotBlank() &&
                        !entry.releaseName.equals("v${entry.versionName}", ignoreCase = true) &&
                        !entry.releaseName.equals("CTECS v${entry.versionName}", ignoreCase = true)
                    ) {
                        Text(
                            text = entry.releaseName,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = dialogColors.titleColor
                        )
                    }

                    if (entry.newFeatures.isNotEmpty()) {
                        DynamicReleaseCategoryBlock(
                            categoryTitle = "New Features",
                            items = entry.newFeatures,
                            icon = Icons.Default.Stars,
                            accentColor = c.accent,
                            surfaceColor = dialogColors.containerColor,
                            titleColor = dialogColors.titleColor,
                            textSecondaryColor = dialogColors.textSecondaryColor
                        )
                    }
                    if (entry.improvements.isNotEmpty()) {
                        DynamicReleaseCategoryBlock(
                            categoryTitle = "Improvements",
                            items = entry.improvements,
                            icon = Icons.AutoMirrored.Filled.TrendingUp,
                            accentColor = c.accentSecondary,
                            surfaceColor = dialogColors.containerColor,
                            titleColor = dialogColors.titleColor,
                            textSecondaryColor = dialogColors.textSecondaryColor
                        )
                    }
                    if (entry.bugFixes.isNotEmpty()) {
                        DynamicReleaseCategoryBlock(
                            categoryTitle = "Bug Fixes",
                            items = entry.bugFixes,
                            icon = Icons.Default.Build,
                            accentColor = c.success,
                            surfaceColor = dialogColors.containerColor,
                            titleColor = dialogColors.titleColor,
                            textSecondaryColor = dialogColors.textSecondaryColor
                        )
                    }
                    if (entry.allItems.isEmpty()) {
                        Text(
                            text = entry.rawNotes.ifBlank {
                                "No detailed release notes available for this version."
                            },
                            fontSize = 12.sp,
                            color = dialogColors.textSecondaryColor,
                            lineHeight = 17.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DynamicReleaseCategoryBlock(
    categoryTitle: String,
    items: List<WhatsNewFeature>,
    icon: ImageVector,
    accentColor: Color,
    surfaceColor: Color,
    titleColor: Color,
    textSecondaryColor: Color,
    sectionTag: String? = null
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = surfaceColor,
        modifier = Modifier
            .fillMaxWidth()
            .then(if (sectionTag != null) Modifier.testTag(sectionTag) else Modifier)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(accentColor.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(14.dp)
                    )
                }
                Text(
                    text = categoryTitle,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = accentColor
                )
            }

            items.forEach { item ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Box(
                        modifier = Modifier
                            .padding(top = 6.dp)
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(accentColor.copy(alpha = 0.75f))
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        if (item.title.isNotBlank()) {
                            Text(
                                text = item.title,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = titleColor,
                                lineHeight = 17.sp
                            )
                        }
                        if (item.description.isNotBlank()) {
                            Text(
                                text = item.description,
                                fontSize = 11.8.sp,
                                color = textSecondaryColor,
                                lineHeight = 16.sp
                            )
                        }
                    }
                }
            }
        }
    }
}
