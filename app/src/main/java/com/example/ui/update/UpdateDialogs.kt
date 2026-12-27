package com.example.ui.update

import androidx.compose.animation.AnimatedVisibility
import com.example.ui.components.AnimatedRefreshIcon
import com.example.ui.components.rememberRefreshHapticAction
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
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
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
import com.example.update.AppReleaseChannel
import com.example.update.AppReleaseInfo
import com.example.update.AppUpdateManager
import com.example.update.ChangelogCategoryGroup
import com.example.update.ChangelogSourceStatus
import com.example.update.ReleaseChangeCategory
import com.example.update.StableReleaseNoteEntry
import com.example.update.WhatsNewFeature
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import com.example.community.WhatsAppCommunityInvitationManager
import com.example.update.WhatsAppUpdateAnnouncementBuilder
import com.example.update.WhatsNewManager

@Composable
private fun ChangelogSourceStatusLabel(
    status: ChangelogSourceStatus,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    val dotColor = when (status) {
        ChangelogSourceStatus.LIVE -> c.success
        ChangelogSourceStatus.CACHED -> c.accent
        ChangelogSourceStatus.DEFAULT -> c.textMuted
    }
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = dotColor.copy(alpha = 0.13f),
        modifier = modifier.testTag("changelog_source_status_badge")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = status.label,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = dotColor,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun categoryIconAndAccent(category: String): Pair<ImageVector, Color> {
    val c = CtecsTheme.colors
    val lower = category.lowercase()
    return when {
        lower.contains("bug") || lower.contains("fix") -> Icons.Default.Build to c.success
        lower.contains("perf") -> Icons.Default.Speed to c.warning
        lower.contains("ui") || lower.contains("ux") -> Icons.Default.Palette to c.accent
        lower.contains("enhanc") || lower.contains("improv") -> Icons.Default.AutoAwesome to c.accent
        else -> Icons.Default.Stars to c.accent
    }
}

@Composable
private fun categorySectionTag(prefix: String, category: String): String {
    val lower = category.lowercase()
    return when {
        lower.contains("bug") || lower.contains("fix") -> "${prefix}_section_bug_fixes"
        lower.contains("new feature") || lower == "features" -> "${prefix}_section_features"
        lower.contains("what's new") -> "${prefix}_section_default"
        else -> "${prefix}_section_${lower.replace(Regex("[^a-z0-9]+"), "_").trim('_')}"
    }
}

@Composable
fun UpdateAvailableDialog(
    releaseInfo: AppReleaseInfo,
    isDownloading: Boolean,
    downloadProgress: Float,
    onDownloadAndInstall: () -> Unit,
    onDismiss: () -> Unit,
    isBetaBuild: Boolean = AppReleaseChannel.current() == AppReleaseChannel.BETA
) {
    val dialogColors = rememberDialogColors()
    val c = CtecsTheme.colors
    val isBetaUpdate = isBetaBuild && (releaseInfo.isBeta || releaseInfo.channel.equals("beta", ignoreCase = true))
    val accentColor = if (isBetaUpdate) c.warning else c.accent
    val formattedDate = remember(releaseInfo.publishedAt) {
        AppUpdateManager.formatReleaseDate(releaseInfo.publishedAt)
    }

    val resolvedGroups = remember(releaseInfo.changelogCategories, releaseInfo.releaseNotes) {
        if (releaseInfo.changelogCategories.isNotEmpty()) {
            releaseInfo.changelogCategories
        } else {
            val structured = WhatsNewManager.parseStructuredReleaseNotes(releaseInfo.releaseNotes)
            val groups = mutableListOf<ChangelogCategoryGroup>()
            if (structured.newFeatures.isNotEmpty()) {
                groups.add(
                    ChangelogCategoryGroup(
                        category = "New Features",
                        items = structured.newFeatures.map { f ->
                            if (f.description.isNotBlank()) "${f.title}: ${f.description}" else f.title
                        }
                    )
                )
            }
            val fixes = structured.bugFixes + structured.improvements
            if (fixes.isNotEmpty()) {
                groups.add(
                    ChangelogCategoryGroup(
                        category = "Bug Fixes",
                        items = fixes.map { f ->
                            if (f.description.isNotBlank()) "${f.title}: ${f.description}" else f.title
                        }
                    )
                )
            }
            groups.ifEmpty { WhatsNewManager.buildDefaultCategoryGroups() }
        }
    }

    val effectiveStatus = remember(releaseInfo.changelogCategories, releaseInfo.changelogSourceStatus, resolvedGroups) {
        if (releaseInfo.changelogCategories.isEmpty() &&
            resolvedGroups == WhatsNewManager.buildDefaultCategoryGroups()
        ) {
            ChangelogSourceStatus.DEFAULT
        } else {
            releaseInfo.changelogSourceStatus
        }
    }

    AlertDialog(
        onDismissRequest = { if (!isDownloading) onDismiss() },
        shape = dialogColors.shape,
        containerColor = dialogColors.containerColor,
        tonalElevation = 0.dp,
        modifier = Modifier.testTag("update_available_dialog"),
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
                Spacer(modifier = Modifier.height(5.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (formattedDate.isNotBlank()) {
                        Text(
                            text = "Released $formattedDate",
                            fontSize = 11.sp,
                            color = dialogColors.textSecondaryColor
                        )
                    }
                    ChangelogSourceStatusLabel(status = effectiveStatus)
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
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

                // Dynamic categorized release notes from unified changelog.json (or default fallback)
                resolvedGroups.forEach { group ->
                    val (icon, groupAccent) = categoryIconAndAccent(group.category)
                    DynamicStringCategoryBlock(
                        categoryTitle = group.category,
                        items = group.items,
                        icon = icon,
                        accentColor = groupAccent,
                        surfaceColor = dialogColors.surfaceColor,
                        titleColor = dialogColors.titleColor
                    )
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
                if (!isBetaUpdate) {
                    val context = LocalContext.current
                    val stableAnnouncement = remember(releaseInfo) {
                        WhatsAppUpdateAnnouncementBuilder.buildFromReleaseInfo(releaseInfo)
                    }
                    if (!stableAnnouncement.isNullOrBlank()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    clipboard?.setPrimaryClip(ClipData.newPlainText("CTECS Update", stableAnnouncement))
                                    val launched = WhatsAppCommunityInvitationManager.shareAnnouncementOnWhatsApp(
                                        context = context,
                                        message = stableAnnouncement
                                    )
                                    Toast.makeText(
                                        context,
                                        if (launched) {
                                            "Announcement ready to share in WhatsApp"
                                        } else {
                                            "Announcement copied to clipboard"
                                        },
                                        Toast.LENGTH_SHORT
                                    ).show()
                                },
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(0.8.dp, Color(0xFF25D366).copy(alpha = 0.65f)),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("share_whatsapp_announcement_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Share,
                                    contentDescription = "Share announcement on WhatsApp",
                                    tint = Color(0xFF25D366),
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Share on WhatsApp",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = dialogColors.titleColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    WhatsAppCommunityInvitationManager.openWhatsAppGroupInvite(context)
                                },
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(0.8.dp, dialogColors.textSecondaryColor.copy(alpha = 0.35f)),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("open_whatsapp_group_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.OpenInNew,
                                    contentDescription = "Open WhatsApp group",
                                    tint = dialogColors.textSecondaryColor,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "Group",
                                    fontSize = 11.5.sp,
                                    color = dialogColors.textSecondaryColor,
                                    maxLines = 1
                                )
                            }
                        }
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
    sourceStatus: ChangelogSourceStatus? = null,
    onRefresh: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val dialogColors = rememberDialogColors()
    val c = CtecsTheme.colors

    val displayVersion = releaseEntry?.versionName?.ifBlank { versionName } ?: versionName
    val displayDate = releaseEntry?.formattedDate.orEmpty()

    val explicitCategoryGroups = remember(releaseEntry) {
        releaseEntry?.categories?.filter { it.items.isNotEmpty() }.orEmpty()
    }

    val newFeatures = remember(releaseEntry, features) {
        releaseEntry?.newFeatures ?: features.filter {
            it.category.equals(ReleaseChangeCategory.NEW_FEATURES.key, ignoreCase = true) ||
                (!it.category.equals(ReleaseChangeCategory.IMPROVEMENTS.key, ignoreCase = true) &&
                    !it.category.equals(ReleaseChangeCategory.BUG_FIXES.key, ignoreCase = true))
        }
    }
    val bugFixes = remember(releaseEntry, features) {
        if (releaseEntry != null) {
            releaseEntry.bugFixes + releaseEntry.improvements
        } else {
            features.filter {
                it.category.equals(ReleaseChangeCategory.BUG_FIXES.key, ignoreCase = true) ||
                    it.category.equals(ReleaseChangeCategory.IMPROVEMENTS.key, ignoreCase = true)
            }
        }
    }
    val hasExplicitGroups = explicitCategoryGroups.isNotEmpty()
    val hasLegacyItems = newFeatures.isNotEmpty() || bugFixes.isNotEmpty()
    val hasCategorizedItems = hasExplicitGroups || hasLegacyItems

    val effectiveStatus = remember(sourceStatus, releaseEntry, hasCategorizedItems) {
        when {
            !hasCategorizedItems -> ChangelogSourceStatus.DEFAULT
            sourceStatus != null -> sourceStatus
            releaseEntry != null -> releaseEntry.sourceStatus
            else -> ChangelogSourceStatus.LIVE
        }
    }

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
                Spacer(modifier = Modifier.height(6.dp))
                ChangelogSourceStatusLabel(status = effectiveStatus)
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
                if (isLoading && !hasCategorizedItems) {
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
                } else if (hasExplicitGroups) {
                    explicitCategoryGroups.forEach { group ->
                        val (icon, accent) = categoryIconAndAccent(group.category)
                        DynamicStringCategoryBlock(
                            categoryTitle = group.category,
                            items = group.items,
                            icon = icon,
                            accentColor = accent,
                            surfaceColor = dialogColors.surfaceColor,
                            titleColor = dialogColors.titleColor,
                            sectionTag = categorySectionTag("whats_new", group.category)
                        )
                    }
                } else if (hasLegacyItems) {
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
                } else {
                    // Automatic Default Changelog — NEVER show "Release Notes Unavailable" or empty screen!
                    DefaultChangelogFallbackBlock(
                        surfaceColor = dialogColors.surfaceColor,
                        titleColor = dialogColors.titleColor,
                        accentColor = c.accent,
                        containerTag = "whats_new_default_fallback",
                        onRefresh = onRefresh,
                        refreshButtonTag = "whats_new_retry_btn"
                    )
                }

                if (hasCategorizedItems && onRefresh != null && effectiveStatus != ChangelogSourceStatus.LIVE) {
                    val triggerWhatsNewRefresh = rememberRefreshHapticAction(
                        isRefreshing = false,
                        onRefresh = onRefresh
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            onClick = triggerWhatsNewRefresh,
                            modifier = Modifier.testTag("whats_new_retry_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("Refresh", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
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
    sourceStatus: ChangelogSourceStatus = ChangelogSourceStatus.LIVE,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit,
    isBetaBuild: Boolean = AppReleaseChannel.current() == AppReleaseChannel.BETA
) {
    val c = CtecsTheme.colors
    val dialogColors = rememberDialogColors()
    val visibleHistory = remember(history, isBetaBuild) {
        if (history.isEmpty()) {
            emptyList()
        } else if (!isBetaBuild) {
            // Strict Stable isolation: NEVER allow any Beta entry to leak into Stable release history
            val stableOnly = history.filter { !it.isBeta }
            WhatsNewManager.filterReleasesForChannelPolicy(
                entries = stableOnly,
                channel = AppReleaseChannel.STABLE,
                installedVersion = BuildConfig.VERSION_NAME
            )
        } else {
            val filtered = WhatsNewManager.filterReleasesForChannelPolicy(
                entries = history,
                channel = AppReleaseChannel.BETA,
                installedVersion = BuildConfig.VERSION_NAME
            )
            filtered.ifEmpty { history.take(WhatsNewManager.MAX_STABLE_RELEASES) }
        }
    }
    val effectiveStatus = remember(visibleHistory, sourceStatus) {
        when {
            visibleHistory.isEmpty() -> ChangelogSourceStatus.DEFAULT
            visibleHistory.all { it.sourceStatus == ChangelogSourceStatus.DEFAULT } -> ChangelogSourceStatus.DEFAULT
            else -> sourceStatus
        }
    }
    var expandedVersions by remember(visibleHistory) {
        mutableStateOf(
            visibleHistory.firstOrNull()?.versionName?.let { setOf(it) } ?: emptySet()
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
            shape = RoundedCornerShape(20.dp),
            color = dialogColors.containerColor,
            tonalElevation = 0.dp,
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 20.dp)
                .widthIn(max = 500.dp)
                .fillMaxWidth()
                .heightIn(max = 580.dp)
                .testTag("release_history_dialog")
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Compact Header with Status Badge & Manual Refresh
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 10.dp),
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
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(c.accent.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.History,
                                contentDescription = null,
                                tint = c.accent,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = "What's New & Change Log",
                                fontSize = 14.5.sp,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = dialogColors.titleColor,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = if (isBetaBuild && visibleHistory.any { it.isBeta }) "Latest Releases" else "Latest Stable Releases",
                                    fontSize = 11.sp,
                                    color = dialogColors.textSecondaryColor
                                )
                                ChangelogSourceStatusLabel(status = effectiveStatus)
                            }
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val triggerReleaseHistoryRefresh = rememberRefreshHapticAction(
                            isRefreshing = isLoading,
                            onRefresh = onRefresh
                        )
                        IconButton(
                            onClick = triggerReleaseHistoryRefresh,
                            enabled = !isLoading,
                            modifier = Modifier.testTag("release_history_refresh_btn")
                        ) {
                            AnimatedRefreshIcon(
                                isRefreshing = isLoading,
                                tint = c.accent,
                                size = 19.dp,
                                contentDescription = "Refresh release notes"
                            )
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

                // Body (Latest Stable Releases + Beta according to channel policy, or Default Changelog)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                        .testTag("release_history_list"),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (visibleHistory.isEmpty() && isLoading) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(dialogColors.surfaceColor)
                                .padding(14.dp)
                                .testTag("release_history_loading_state"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = c.accent
                            )
                            Text(
                                text = "Fetching latest release notes...",
                                fontSize = 12.5.sp,
                                color = dialogColors.textSecondaryColor
                            )
                        }
                    } else if (visibleHistory.isEmpty()) {
                        // Automatic Default Changelog — NEVER show "Release Notes Unavailable" or empty list!
                        DefaultChangelogFallbackBlock(
                            surfaceColor = dialogColors.surfaceColor,
                            titleColor = dialogColors.titleColor,
                            accentColor = c.accent,
                            containerTag = "release_history_default_fallback",
                            onRefresh = onRefresh,
                            refreshButtonTag = "release_history_retry_btn"
                        )
                    } else {
                        visibleHistory.forEach { entry ->
                            val isExpanded = entry.versionName in expandedVersions
                            VersionReleaseHistoryCard(
                                entry = entry,
                                isExpanded = isExpanded,
                                allowBetaBadge = isBetaBuild,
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
private fun DefaultChangelogFallbackBlock(
    surfaceColor: Color,
    titleColor: Color,
    accentColor: Color,
    containerTag: String,
    onRefresh: (() -> Unit)? = null,
    refreshButtonTag: String? = null
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = surfaceColor,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(containerTag)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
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
                        imageVector = Icons.Default.Stars,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(14.dp)
                    )
                }
                Text(
                    text = WhatsNewManager.DEFAULT_CHANGELOG_HEADING,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = accentColor
                )
            }

            listOf(
                WhatsNewManager.DEFAULT_CHANGELOG_BUG_FIX_ITEM,
                WhatsNewManager.DEFAULT_CHANGELOG_FEATURE_ITEM
            ).forEach { bullet ->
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
                    Text(
                        text = bullet,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = titleColor,
                        lineHeight = 17.sp,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            if (onRefresh != null) {
                val triggerFallbackRefresh = rememberRefreshHapticAction(
                    isRefreshing = false,
                    onRefresh = onRefresh
                )
                TextButton(
                    onClick = triggerFallbackRefresh,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 34.dp)
                        .then(if (refreshButtonTag != null) Modifier.testTag(refreshButtonTag) else Modifier)
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Refresh", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun VersionReleaseHistoryCard(
    entry: StableReleaseNoteEntry,
    isExpanded: Boolean,
    allowBetaBadge: Boolean = AppReleaseChannel.current() == AppReleaseChannel.BETA,
    onToggleExpand: () -> Unit
) {
    val c = CtecsTheme.colors
    val dialogColors = rememberDialogColors()
    val explicitCategoryGroups = remember(entry) {
        entry.categories.filter { it.items.isNotEmpty() }
    }
    val mergedBugFixes = remember(entry) { entry.bugFixes + entry.improvements }
    val hasLegacyItems = entry.newFeatures.isNotEmpty() || mergedBugFixes.isNotEmpty()

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = dialogColors.surfaceColor,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("release_history_item_${entry.versionName}")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Header: Version number, optional Beta badge (Beta builds only), and release date
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpand)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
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
                        if (allowBetaBadge && entry.isBeta) {
                            Surface(
                                shape = RoundedCornerShape(5.dp),
                                color = c.warning.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = "BETA",
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = c.warning,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                        }
                    }
                    if (entry.formattedDate.isNotBlank()) {
                        Text(
                            text = entry.formattedDate,
                            fontSize = 11.sp,
                            color = dialogColors.textSecondaryColor
                        )
                    }
                }

                Icon(
                    imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (isExpanded) "Collapse" else "Expand",
                    tint = dialogColors.textSecondaryColor,
                    modifier = Modifier.size(18.dp)
                )
            }

            AnimatedVisibility(visible = isExpanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SmartFadeDivider(color = c.subtleSeparator)

                    when {
                        explicitCategoryGroups.isNotEmpty() -> {
                            explicitCategoryGroups.forEach { group ->
                                val (icon, accent) = categoryIconAndAccent(group.category)
                                DynamicStringCategoryBlock(
                                    categoryTitle = group.category,
                                    items = group.items,
                                    icon = icon,
                                    accentColor = accent,
                                    surfaceColor = dialogColors.containerColor,
                                    titleColor = dialogColors.titleColor
                                )
                            }
                        }
                        hasLegacyItems -> {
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
                            if (mergedBugFixes.isNotEmpty()) {
                                DynamicReleaseCategoryBlock(
                                    categoryTitle = "Bug Fixes",
                                    items = mergedBugFixes,
                                    icon = Icons.Default.Build,
                                    accentColor = c.success,
                                    surfaceColor = dialogColors.containerColor,
                                    titleColor = dialogColors.titleColor,
                                    textSecondaryColor = dialogColors.textSecondaryColor
                                )
                            }
                        }
                        else -> {
                            // Automatic Default Changelog — NEVER show "Release notes are unavailable for this version."
                            DefaultChangelogFallbackBlock(
                                surfaceColor = dialogColors.containerColor,
                                titleColor = dialogColors.titleColor,
                                accentColor = c.accent,
                                containerTag = "release_history_entry_fallback_${entry.versionName}"
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DynamicStringCategoryBlock(
    categoryTitle: String,
    items: List<String>,
    icon: ImageVector,
    accentColor: Color,
    surfaceColor: Color,
    titleColor: Color,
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

            items.forEach { text ->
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
                    Text(
                        text = text,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = titleColor,
                        lineHeight = 17.sp,
                        modifier = Modifier.weight(1f)
                    )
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
