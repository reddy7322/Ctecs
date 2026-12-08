package com.example.ui.settings

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.BuildConfig
import com.example.R
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.SmartFadeDivider
import com.example.ui.theme.rememberDialogColors
import com.example.ui.update.ReleaseHistoryDialog
import com.example.update.AppReleaseChannel
import com.example.update.AppReleaseInfo
import com.example.update.StableReleaseNoteEntry

/**
 * Sleek, compact, borderless Dark / Light theme selector placed directly at the top
 * of the Settings Page for instant AMOLED True-Black Dark Mode & Clean White Light Mode switching.
 */
@Composable
fun MinimalistThemeSelectorBar(
    themeMode: String,
    isCurrentlyDark: Boolean,
    onSelectThemeMode: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    val normalized = themeMode.trim().lowercase()
    val isDarkSelected = normalized == "dark" || normalized == "amoled" || (normalized == "system" && isCurrentlyDark)
    val isLightSelected = !isDarkSelected

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(c.surface)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag("settings_appearance_section"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Appearance",
                        color = c.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    ScopedSettingSaveBadge(settingKey = "theme_mode")
                }
                Text(
                    text = if (isDarkSelected) "True Black AMOLED Dark" else "Clean Minimalist Light",
                    color = c.textSecondary,
                    fontSize = 11.5.sp
                )
            }
            // Compact Dark / Light toggle pill
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(c.secondarySurface)
                    .padding(3.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ThemeModePillButton(
                    label = "Dark",
                    icon = Icons.Rounded.DarkMode,
                    selected = isDarkSelected,
                    onClick = { onSelectThemeMode("dark") },
                    modifier = Modifier.testTag("theme_mode_dark")
                )
                ThemeModePillButton(
                    label = "Light",
                    icon = Icons.Rounded.LightMode,
                    selected = isLightSelected,
                    onClick = { onSelectThemeMode("light") },
                    modifier = Modifier.testTag("theme_mode_light")
                )
            }
        }
    }
}

@Composable
private fun ThemeModePillButton(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    val containerColor by animateColorAsState(
        targetValue = if (selected) c.accent else Color.Transparent,
        animationSpec = tween(180),
        label = "theme_pill_bg_$label"
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) c.onAccent else c.textSecondary,
        animationSpec = tween(180),
        label = "theme_pill_fg_$label"
    )
    val scale by animateFloatAsState(
        targetValue = if (selected) 1f else 0.96f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "theme_pill_scale_$label"
    )

    Row(
        modifier = modifier
            .scale(scale)
            .defaultMinSize(minWidth = 70.dp, minHeight = 40.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(containerColor)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics {
                stateDescription = if (selected) "Selected" else "Not selected"
            }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = "$label theme",
            tint = contentColor,
            modifier = Modifier.size(15.dp)
        )
        Text(
            text = label,
            color = contentColor,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1
        )
    }
}

/**
 * Permanently visible App Information section directly on the main Settings Page.
 *
 * STRICT RULES:
 * - NO dropdown, NO expand/collapse, NO chevron, NO hidden content, NO separate page.
 * - Preserves all existing App Information details (app icon, CTECS name, version & build,
 *   release channel, update checker, reset defaults, exact developer credit).
 */
@Composable
fun AlwaysVisibleAppInfoSection(
    isCheckingUpdate: Boolean,
    availableUpdate: AppReleaseInfo?,
    isDownloadingUpdate: Boolean,
    updateDownloadProgress: Float,
    onCheckForUpdate: () -> Unit,
    onDownloadAndInstallUpdate: () -> Unit,
    onRequestResetDefaults: () -> Unit,
    releaseHistory: List<StableReleaseNoteEntry> = emptyList(),
    isLoadingReleaseNotes: Boolean = false,
    releaseNotesError: String? = null,
    changelogSourceStatus: com.example.update.ChangelogSourceStatus = com.example.update.ChangelogSourceStatus.LIVE,
    onRefreshReleaseNotes: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    val context = LocalContext.current
    val currentChannel = remember { AppReleaseChannel.current() }
    val isBetaApp = currentChannel == AppReleaseChannel.BETA
    val channelColor = if (isBetaApp) {
        if (c.isDark) Color(0xFFA78BFA) else Color(0xFF7C3AED)
    } else {
        c.accent
    }

    val appName = remember(context) {
        try {
            context.getString(R.string.app_name)
        } catch (_: Exception) {
            "CTECS"
        }
    }

    var showSharePopup by rememberSaveable { mutableStateOf(false) }
    var showReleaseHistoryDialog by rememberSaveable { mutableStateOf(false) }

    val appIconBitmap = remember(context) {
        try {
            val drawable = context.packageManager.getApplicationIcon(context.packageName)
            val width = drawable.intrinsicWidth.coerceIn(64, 144)
            val height = drawable.intrinsicHeight.coerceIn(64, 144)
            val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            drawable.setBounds(0, 0, canvas.width, canvas.height)
            drawable.draw(canvas)
            bmp.asImageBitmap()
        } catch (_: Exception) {
            null
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(c.surface)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag("settings_app_info_section"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // App Icon + CTECS Name + Channel Badge + Animated Share App + Version & Build
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (appIconBitmap != null) {
                Image(
                    bitmap = appIconBitmap,
                    contentDescription = "$appName app icon",
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(12.dp))
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(c.accent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "CT",
                        color = c.accent,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f, fill = false)
                    ) {
                        Text(
                            text = if (appName.equals("Ctecs", ignoreCase = true)) "CTECS" else appName,
                            color = c.textPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("app_info_name")
                        )
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = channelColor.copy(alpha = 0.15f)
                        ) {
                            Text(
                                text = if (isBetaApp) "BETA" else "STABLE",
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = channelColor,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    CompactAnimatedShareAppButton(
                        onClick = {
                            if (!showSharePopup) {
                                showSharePopup = true
                            }
                        }
                    )
                }
                Text(
                    text = "Version ${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
                    color = c.textSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.testTag("app_info_version")
                )
                Text(
                    text = if (isBetaApp) "Update Channel: Beta" else "Update Channel: Stable",
                    color = c.textMuted,
                    fontSize = 11.sp
                )
            }
        }

        // Available Update Status (preserved exactly from existing implementation)
        availableUpdate?.let { updateInfo ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(c.secondarySurface)
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SystemUpdate,
                            contentDescription = null,
                            tint = channelColor,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Update Available: ${updateInfo.tagName}",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            color = c.textPrimary
                        )
                    }
                    if (updateInfo.apkSize > 0) {
                        Text(
                            text = "%.1f MB".format(updateInfo.apkSize / (1024.0 * 1024.0)),
                            fontSize = 11.sp,
                            color = c.textSecondary
                        )
                    }
                }

                if (isDownloadingUpdate) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Downloading update...", fontSize = 11.sp, color = channelColor)
                        Text(
                            "${(updateDownloadProgress * 100).toInt()}%",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = c.textPrimary
                        )
                    }
                    LinearProgressIndicator(
                        progress = { updateDownloadProgress },
                        color = channelColor,
                        trackColor = c.elevatedSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(CircleShape)
                    )
                } else {
                    Button(
                        onClick = onDownloadAndInstallUpdate,
                        colors = ButtonDefaults.buttonColors(containerColor = channelColor, contentColor = Color.White),
                        elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 44.dp)
                    ) {
                        Icon(Icons.Rounded.SystemUpdate, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Download & Install Update", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        // Sleek Action Row: Check for Updates + Reset All Settings
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (isCheckingUpdate) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 44.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(c.secondarySurface)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = channelColor)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Checking...", fontSize = 12.sp, color = c.textSecondary)
                }
            } else {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 44.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(c.secondarySurface)
                        .clickable(onClick = onCheckForUpdate)
                        .padding(horizontal = 10.dp, vertical = 10.dp)
                        .testTag("app_info_check_updates_btn"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SystemUpdate,
                        contentDescription = "Check for updates",
                        tint = channelColor,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isBetaApp) "Beta Updates" else "Check Updates",
                        color = c.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 44.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(c.error.copy(alpha = if (c.isDark) 0.14f else 0.09f))
                    .clickable(onClick = onRequestResetDefaults)
                    .padding(horizontal = 10.dp, vertical = 10.dp)
                    .testTag("app_info_reset_defaults_btn"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Restore,
                    contentDescription = "Reset all settings to defaults",
                    tint = c.error,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Reset Defaults",
                    color = c.error,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // What's New & Change Log History Entry
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 38.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(c.secondarySurface)
                .clickable {
                    showReleaseHistoryDialog = true
                    onRefreshReleaseNotes()
                }
                .padding(horizontal = 12.dp, vertical = 8.dp)
                .testTag("app_info_changelog_btn"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Rounded.History,
                    contentDescription = "What's New and Change Log",
                    tint = c.accent,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "What's New & Change Log",
                    color = c.textPrimary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val summaryLabel = when {
                    releaseHistory.isNotEmpty() -> "v${releaseHistory.first().versionName}"
                    isLoadingReleaseNotes -> "Syncing..."
                    else -> "History"
                }
                Text(
                    text = summaryLabel,
                    color = c.textMuted,
                    fontSize = 11.sp,
                    maxLines = 1
                )
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = c.textMuted,
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        SmartFadeDivider(color = c.subtleSeparator)

        // Preserved exact Developer Credit
        Text(
            text = "Made with ❤️ madhureddyainala",
            color = c.textSecondary,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("app_info_developer_credit")
        )
    }

    if (showSharePopup) {
        SmartShareAppPopup(
            appName = appName,
            appIconBitmap = appIconBitmap,
            onShareNow = {
                showSharePopup = false
                launchCtecsNativeShareSheet(context)
            },
            onDismiss = { showSharePopup = false }
        )
    }

    if (showReleaseHistoryDialog) {
        ReleaseHistoryDialog(
            history = releaseHistory,
            isLoading = isLoadingReleaseNotes,
            errorMessage = releaseNotesError,
            sourceStatus = changelogSourceStatus,
            onRefresh = onRefreshReleaseNotes,
            onDismiss = { showReleaseHistoryDialog = false }
        )
    }
}

internal const val CTECS_OFFICIAL_WEBSITE_URL = "https://ctecs.tvtel.workers.dev/"
internal const val CTECS_SHARE_SUBJECT = "CTECS – Highway Timestamp Camera Pro"
internal const val CTECS_SHARE_MESSAGE =
    "CTECS – Highway Timestamp Camera Pro\n\nExplore and download the official CTECS app:\n\nhttps://ctecs.tvtel.workers.dev/"

internal fun buildCtecsShareChooserIntent(context: Context): Intent {
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, CTECS_SHARE_SUBJECT)
        putExtra(Intent.EXTRA_TEXT, CTECS_SHARE_MESSAGE)
    }
    return Intent.createChooser(sendIntent, "Share CTECS").apply {
        if (context !is Activity) {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}

private fun launchCtecsNativeShareSheet(context: Context) {
    try {
        context.startActivity(buildCtecsShareChooserIntent(context))
    } catch (_: Exception) {
    }
}

@Composable
private fun CompactAnimatedShareAppButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    val infiniteTransition = rememberInfiniteTransition(label = "share_app_btn_pulse")
    val glowAlpha by infiniteTransition.animateFloat(
        initialValue = if (c.isDark) 0.12f else 0.08f,
        targetValue = if (c.isDark) 0.24f else 0.17f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "share_btn_glow"
    )
    val iconScale by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = 1.12f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "share_btn_icon_scale"
    )

    Row(
        modifier = modifier
            .defaultMinSize(minHeight = 30.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(c.accent.copy(alpha = glowAlpha))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp)
            .testTag("app_info_share_app_btn"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.Share,
            contentDescription = "Share App",
            tint = c.accent,
            modifier = Modifier
                .size(13.dp)
                .scale(iconScale)
        )
        Text(
            text = "Share App",
            color = c.accent,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
private fun SmartShareAppPopup(
    appName: String,
    appIconBitmap: ImageBitmap?,
    onShareNow: () -> Unit,
    onDismiss: () -> Unit
) {
    val c = CtecsTheme.colors
    val dialogColors = rememberDialogColors()
    val visibleState = remember { MutableTransitionState(false) }
    var dismissRequested by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        visibleState.targetState = true
    }
    LaunchedEffect(dismissRequested, visibleState.isIdle, visibleState.currentState) {
        if (dismissRequested && visibleState.isIdle && !visibleState.currentState) {
            onDismiss()
        }
    }

    val requestAnimatedDismiss = {
        if (!dismissRequested) {
            dismissRequested = true
            visibleState.targetState = false
        }
    }

    val infiniteTransition = rememberInfiniteTransition(label = "share_popup_glow")
    val haloScale by infiniteTransition.animateFloat(
        initialValue = 0.96f,
        targetValue = 1.07f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "share_popup_halo_scale"
    )
    val haloAlpha by infiniteTransition.animateFloat(
        initialValue = if (c.isDark) 0.14f else 0.10f,
        targetValue = if (c.isDark) 0.30f else 0.22f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "share_popup_halo_alpha"
    )

    Dialog(
        onDismissRequest = requestAnimatedDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
    ) {
        AnimatedVisibility(
            visibleState = visibleState,
            enter = fadeIn(tween(200)) +
                scaleIn(initialScale = 0.90f, animationSpec = tween(220, easing = FastOutSlowInEasing)) +
                slideInVertically(initialOffsetY = { it / 10 }, animationSpec = tween(220, easing = FastOutSlowInEasing)),
            exit = fadeOut(tween(140)) + scaleOut(targetScale = 0.94f, animationSpec = tween(140))
        ) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = dialogColors.containerColor,
                tonalElevation = 0.dp,
                modifier = Modifier
                    .padding(horizontal = 24.dp, vertical = 16.dp)
                    .widthIn(max = 360.dp)
                    .fillMaxWidth()
                    .testTag("share_app_popup")
            ) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp, vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                            Spacer(modifier = Modifier.height(4.dp))

                            // Glowing CTECS App Logo + Animated Share Icon Badge
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.size(76.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(72.dp)
                                        .scale(haloScale)
                                        .clip(CircleShape)
                                        .background(c.accent.copy(alpha = haloAlpha))
                                )
                                if (appIconBitmap != null) {
                                    Image(
                                        bitmap = appIconBitmap,
                                        contentDescription = "$appName logo",
                                        modifier = Modifier
                                            .size(56.dp)
                                            .clip(RoundedCornerShape(15.dp))
                                            .testTag("share_app_popup_logo")
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(56.dp)
                                            .clip(RoundedCornerShape(15.dp))
                                            .background(c.accent.copy(alpha = 0.18f))
                                            .testTag("share_app_popup_logo"),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "CT",
                                            color = c.accent,
                                            fontSize = 18.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .size(24.dp)
                                        .clip(CircleShape)
                                        .background(c.accent),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Share,
                                        contentDescription = null,
                                        tint = c.onAccent,
                                        modifier = Modifier.size(13.dp)
                                    )
                                }
                            }

                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "Share CTECS with Friends",
                                    color = dialogColors.titleColor,
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Bold,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.testTag("share_app_popup_title")
                                )
                                Text(
                                    text = "Share the app with friends and colleagues.",
                                    color = dialogColors.textSecondaryColor,
                                    fontSize = 13.sp,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.testTag("share_app_popup_message")
                                )
                            }

                            // Official Website Display
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(dialogColors.surfaceColor)
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Language,
                                    contentDescription = null,
                                    tint = c.accent,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = CTECS_OFFICIAL_WEBSITE_URL,
                                    color = c.accent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("share_app_popup_url")
                                )
                            }

                            Button(
                                onClick = onShareNow,
                                shape = RoundedCornerShape(12.dp),
                                elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = c.accent,
                                    contentColor = c.onAccent
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 46.dp)
                                    .testTag("share_app_now_btn")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Share,
                                    contentDescription = null,
                                    modifier = Modifier
                                        .size(16.dp)
                                        .scale(haloScale)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Share Now",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        // Compact Top-Right Close (×) Button
                        IconButton(
                            onClick = requestAnimatedDismiss,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(6.dp)
                                .size(34.dp)
                                .testTag("share_app_close_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Close",
                                tint = dialogColors.textSecondaryColor,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
