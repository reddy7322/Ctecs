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
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SettingsBrightness
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Brush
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
import com.example.network.CtecsWorkerConfig
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.SmartFadeDivider
import com.example.ui.theme.pencilOutline
import com.example.ui.theme.rememberDialogColors
import com.example.ui.update.ReleaseHistoryDialog
import com.example.update.AppReleaseChannel
import com.example.update.AppReleaseInfo
import com.example.update.AppUpdateManager
import com.example.update.StableReleaseNoteEntry
import com.example.update.UpdateDownloadHistoryEntry
import com.example.update.UpdateDownloadStatus
import com.example.update.UpdateFormatUtils
import com.example.update.UpdatePreferences
import com.example.update.UpdateStateKind
import com.example.update.UpdateUiState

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
    val isPencilArtLight = normalized == "pencil_art" || normalized == "pencil" || normalized == "pencil_art_light"
    val isPencilArtDark = normalized == "pencil_art_dark"
    val isPencilArtSelected = isPencilArtLight || isPencilArtDark
    val isSystemSelected = normalized == "system" || normalized.isBlank()
    val isDarkSelected = normalized == "dark" || normalized == "amoled"
    val isLightSelected = normalized == "light"

    val description = when {
        isPencilArtDark -> "Pencil Art – Dark Graphite on charcoal paper"
        isPencilArtLight -> "Pencil Art – Graphite Sketch on ivory paper"
        isDarkSelected -> "True Black AMOLED Dark"
        isLightSelected -> "Clean Minimalist Light"
        else -> if (isCurrentlyDark) "System Default (Dark)" else "System Default (Light)"
    }

    val containerShape = RoundedCornerShape(if (c.isPencilArt) 8.dp else 16.dp)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(containerShape)
            .background(c.surface)
            .then(
                if (c.isPencilArt) {
                    Modifier.pencilOutline(
                        color = c.outline,
                        strokeWidth = 1.dp,
                        cornerRadius = 8.dp
                    )
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag("settings_appearance_section"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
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
                text = description,
                color = c.textSecondary,
                fontSize = 11.5.sp
            )
        }

        // Row 1: System Default / Light / Dark
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(if (c.isPencilArt) 6.dp else 12.dp))
                .background(c.secondarySurface)
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ThemeModePillButton(
                label = "System",
                icon = Icons.Rounded.SettingsBrightness,
                selected = isSystemSelected,
                onClick = { onSelectThemeMode("system") },
                modifier = Modifier
                    .weight(1f)
                    .testTag("theme_mode_system")
            )
            ThemeModePillButton(
                label = "Light",
                icon = Icons.Rounded.LightMode,
                selected = isLightSelected,
                onClick = { onSelectThemeMode("light") },
                modifier = Modifier
                    .weight(1f)
                    .testTag("theme_mode_light")
            )
            ThemeModePillButton(
                label = "Dark",
                icon = Icons.Rounded.DarkMode,
                selected = isDarkSelected,
                onClick = { onSelectThemeMode("dark") },
                modifier = Modifier
                    .weight(1f)
                    .testTag("theme_mode_dark")
            )
        }

        // Row 2: Pencil Art – Graphite Sketch (Ivory Paper & Dark Graphite)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(if (c.isPencilArt) 6.dp else 12.dp))
                .background(c.secondarySurface)
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ThemeModePillButton(
                label = "Pencil Art",
                icon = com.example.ui.theme.PencilArtIcons.Pencil,
                selected = isPencilArtLight,
                onClick = { onSelectThemeMode("pencil_art") },
                modifier = Modifier
                    .weight(1f)
                    .testTag("theme_mode_pencil_art")
            )
            ThemeModePillButton(
                label = "Dark Graphite",
                icon = com.example.ui.theme.PencilArtIcons.Pencil,
                selected = isPencilArtDark,
                onClick = { onSelectThemeMode("pencil_art_dark") },
                modifier = Modifier
                    .weight(1f)
                    .testTag("theme_mode_pencil_art_dark")
            )
        }

        // Subtle swatch strip confirming Pencil Art paper & accent palette
        if (isPencilArtSelected) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    com.example.ui.theme.PencilPaperIvory to "Ivory",
                    com.example.ui.theme.PencilGraphite to "Graphite",
                    com.example.ui.theme.PencilSketchOrange to "Sketch",
                    com.example.ui.theme.PencilCalibrationGreen to "Calibrated",
                    com.example.ui.theme.PencilNavigationBlue to "Nav"
                ).forEach { (swatchColor, label) ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(swatchColor)
                                .pencilOutline(c.outline, strokeWidth = 0.75.dp, cornerRadius = 2.dp)
                        )
                        Text(
                            text = label,
                            color = c.textMuted,
                            fontSize = 10.sp,
                            maxLines = 1
                        )
                    }
                }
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
        targetValue = if (selected) 1f else 0.97f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "theme_pill_scale_$label"
    )
    val pillRadius = if (c.isPencilArt) 4.dp else 9.dp

    Row(
        modifier = modifier
            .scale(scale)
            .defaultMinSize(minWidth = 64.dp, minHeight = 42.dp)
            .clip(RoundedCornerShape(pillRadius))
            .background(containerColor)
            .then(
                if (c.isPencilArt && selected) {
                    Modifier.pencilOutline(c.textPrimary.copy(alpha = 0.45f), strokeWidth = 0.9.dp, cornerRadius = pillRadius)
                } else {
                    Modifier
                }
            )
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics {
                stateDescription = if (selected) "Selected" else "Not selected"
            }
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = "$label theme",
            tint = contentColor,
            modifier = Modifier.size(15.dp)
        )
        Spacer(modifier = Modifier.width(5.dp))
        Text(
            text = label,
            color = contentColor,
            fontSize = 11.5.sp,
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
    updateUiState: UpdateUiState = UpdateUiState(
        status = when {
            isDownloadingUpdate -> UpdateStateKind.DOWNLOADING
            isCheckingUpdate -> UpdateStateKind.CHECKING
            availableUpdate != null -> UpdateStateKind.UPDATE_AVAILABLE
            else -> UpdateStateKind.IDLE
        },
        selectedChannel = AppReleaseChannel.current(),
        installedVersionName = BuildConfig.VERSION_NAME,
        installedVersionCode = BuildConfig.VERSION_CODE,
        availableRelease = availableUpdate,
        downloadProgress = updateDownloadProgress
    ),
    selectedUpdateChannel: AppReleaseChannel = updateUiState.selectedChannel,
    allowChannelSwitching: Boolean = AppReleaseChannel.current() == AppReleaseChannel.BETA,
    onSelectUpdateChannel: ((AppReleaseChannel) -> Unit)? = null,
    onOpenUpdateDetails: (() -> Unit)? = null,
    onInstallDownloadedApk: (() -> Unit)? = null,
    updatePreferences: UpdatePreferences = UpdatePreferences(),
    updateDownloadHistory: List<UpdateDownloadHistoryEntry> = emptyList(),
    onPauseUpdateDownload: (() -> Unit)? = null,
    onResumeUpdateDownload: (() -> Unit)? = null,
    onCancelUpdateDownload: (() -> Unit)? = null,
    onAutoCheckChange: ((Boolean) -> Unit)? = null,
    onAutoDownloadChange: ((Boolean) -> Unit)? = null,
    onWifiOnlyChange: ((Boolean) -> Unit)? = null,
    onAllowMobileDataChange: ((Boolean) -> Unit)? = null,
    onBackgroundNotificationsChange: ((Boolean) -> Unit)? = null,
    onClearDownloadHistory: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    val context = LocalContext.current
    val isStableLocked = !allowChannelSwitching
    val currentChannel = if (isStableLocked) AppReleaseChannel.STABLE else selectedUpdateChannel
    val isBetaApp = !isStableLocked && currentChannel == AppReleaseChannel.BETA
    val accentColor = c.accent
    val subtleBorderColor = if (c.isDark) {
        Color.White.copy(alpha = 0.09f)
    } else {
        Color(0xFF0F172A).copy(alpha = 0.08f)
    }
    val separatorColor = if (c.isDark) {
        Color.White.copy(alpha = 0.07f)
    } else {
        Color(0xFF0F172A).copy(alpha = 0.07f)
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
    var showUpdateSettingsExpanded by rememberSaveable { mutableStateOf(false) }
    var showDownloadHistoryDialog by rememberSaveable { mutableStateOf(false) }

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

    val appInfoGradient = remember(c.isDark) {
        if (c.isDark) {
            Brush.verticalGradient(
                0.0f to Color(0xFF161C28).copy(alpha = 0.86f),
                1.0f to Color(0xFF0E131D).copy(alpha = 0.82f)
            )
        } else {
            Brush.verticalGradient(
                0.0f to Color(0xFFFFFFFF).copy(alpha = 0.94f),
                1.0f to Color(0xFFF1F5FA).copy(alpha = 0.90f)
            )
        }
    }
    val softActionSurface = if (c.isDark) {
        Color.White.copy(alpha = 0.06f)
    } else {
        Color(0xFF0F172A).copy(alpha = 0.045f)
    }
    val cardShape = RoundedCornerShape(14.dp)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(appInfoGradient)
            .border(width = 0.75.dp, color = subtleBorderColor, shape = cardShape)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("settings_app_info_section"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // 1. Minimal App Info Header: [Logo] CTECS / Version X.Y.Z + [Share]
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (appIconBitmap != null) {
                Image(
                    bitmap = appIconBitmap,
                    contentDescription = "$appName app icon",
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(9.dp))
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(accentColor.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "CT",
                        color = accentColor,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.dp)
            ) {
                Text(
                    text = if (appName.equals("Ctecs", ignoreCase = true)) "CTECS" else appName,
                    color = c.textPrimary,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("app_info_name")
                )
                Text(
                    text = "Version ${BuildConfig.VERSION_NAME}",
                    color = c.textSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("app_info_version")
                )
            }

            CompactAnimatedShareAppButton(
                onClick = {
                    if (!showSharePopup) {
                        showSharePopup = true
                    }
                }
            )
        }

        // Internal release filtering preserved strictly (never exposed visually as Stable/Beta labels)
        val allowReleaseForUi: (AppReleaseInfo) -> Boolean = { rel ->
            if (isStableLocked) {
                !rel.isBeta &&
                    !rel.isPrerelease &&
                    rel.channel.equals("stable", ignoreCase = true) &&
                    !rel.tagName.contains("beta", ignoreCase = true) &&
                    !rel.versionName.contains("beta", ignoreCase = true)
            } else {
                true
            }
        }
        val effectiveRelease = (availableUpdate
            ?: updateUiState.availableRelease
            ?: updateUiState.lastKnownValidRelease?.takeIf { it.isUpdateAvailable })
            ?.takeIf(allowReleaseForUi)
        val effectiveStatus = when {
            isDownloadingUpdate -> UpdateStateKind.DOWNLOADING
            isCheckingUpdate -> UpdateStateKind.CHECKING
            updateUiState.status != UpdateStateKind.IDLE -> updateUiState.status
            effectiveRelease != null -> UpdateStateKind.UPDATE_AVAILABLE
            else -> UpdateStateKind.IDLE
        }

        // 2. Minimal Update Status (only shown when relevant — no technical details or channel badges)
        when (effectiveStatus) {
            UpdateStateKind.UP_TO_DATE -> {
                if (updateUiState.lastCheckSucceeded) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 2.dp)
                            .testTag("app_info_update_status_up_to_date"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = "Up to date",
                            tint = c.success,
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = "Up to date",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = c.success,
                            maxLines = 1
                        )
                    }
                }
            }

            UpdateStateKind.UPDATE_AVAILABLE -> {
                effectiveRelease?.let { updateInfo ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(9.dp))
                            .background(accentColor.copy(alpha = if (c.isDark) 0.12f else 0.08f))
                            .padding(horizontal = 9.dp, vertical = 6.dp)
                            .testTag("app_info_update_status_available"),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SystemUpdate,
                                contentDescription = null,
                                tint = accentColor,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "Update available",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = c.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (onOpenUpdateDetails != null) {
                                Text(
                                    text = "Details",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = c.textSecondary,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable(onClick = onOpenUpdateDetails)
                                        .padding(horizontal = 5.dp, vertical = 2.dp)
                                        .testTag("app_info_update_notes_btn")
                                )
                            }
                            Text(
                                text = "Update",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(7.dp))
                                    .background(if (!updateInfo.apkDownloadUrl.isNullOrBlank()) accentColor else c.textMuted)
                                    .clickable(enabled = !updateInfo.apkDownloadUrl.isNullOrBlank(), onClick = onDownloadAndInstallUpdate)
                                    .padding(horizontal = 9.dp, vertical = 4.dp)
                                    .testTag("app_info_download_install_btn")
                            )
                        }
                    }
                }
            }

            UpdateStateKind.DOWNLOADING -> {
                val pct = (if (isDownloadingUpdate) updateDownloadProgress else updateUiState.downloadProgress)
                    .coerceIn(0f, 1f)
                val isPaused = updateUiState.isDownloadPaused
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(9.dp))
                        .background(softActionSurface)
                        .padding(horizontal = 9.dp, vertical = 6.dp)
                        .testTag("app_info_update_status_downloading"),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (isPaused) "Paused · ${(pct * 100).toInt()}%" else "Downloading · ${(pct * 100).toInt()}%",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (isPaused) c.warning else accentColor,
                            maxLines = 1
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (isPaused) {
                                Text(
                                    text = "Resume",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = accentColor,
                                    modifier = Modifier
                                        .clickable { onResumeUpdateDownload?.invoke() ?: onDownloadAndInstallUpdate() }
                                        .testTag("app_info_download_resume_btn")
                                )
                            } else if (onPauseUpdateDownload != null) {
                                Text(
                                    text = "Pause",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = accentColor,
                                    modifier = Modifier
                                        .clickable { onPauseUpdateDownload.invoke() }
                                        .testTag("app_info_download_pause_btn")
                                )
                            }
                            if (onCancelUpdateDownload != null) {
                                Text(
                                    text = "Cancel",
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = c.error,
                                    modifier = Modifier
                                        .clickable { onCancelUpdateDownload.invoke() }
                                        .testTag("app_info_download_cancel_btn")
                                )
                            }
                        }
                    }
                    LinearProgressIndicator(
                        progress = { pct },
                        color = if (isPaused) c.warning else accentColor,
                        trackColor = c.elevatedSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(CircleShape)
                    )
                }
            }

            UpdateStateKind.DOWNLOAD_COMPLETED -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp)
                        .testTag("app_info_update_status_download_completed"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        tint = c.success,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = "Verifying update...",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = c.success
                    )
                }
            }

            UpdateStateKind.INSTALLATION_PENDING -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(9.dp))
                        .background(accentColor.copy(alpha = if (c.isDark) 0.12f else 0.08f))
                        .padding(horizontal = 9.dp, vertical = 6.dp)
                        .testTag("app_info_update_status_install_pending"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Ready to install",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = c.textPrimary
                    )
                    Text(
                        text = "Install",
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        modifier = Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .background(accentColor)
                            .clickable { onInstallDownloadedApk?.invoke() ?: onDownloadAndInstallUpdate() }
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                            .testTag("app_info_install_pending_btn")
                    )
                }
            }

            UpdateStateKind.NETWORK_ERROR,
            UpdateStateKind.RATE_LIMITED,
            UpdateStateKind.APK_UNAVAILABLE,
            UpdateStateKind.INCOMPATIBLE_UPDATE -> {
                val statusTint = when (effectiveStatus) {
                    UpdateStateKind.RATE_LIMITED, UpdateStateKind.APK_UNAVAILABLE -> c.warning
                    else -> c.error
                }
                val statusTag = when (effectiveStatus) {
                    UpdateStateKind.RATE_LIMITED -> "app_info_update_status_rate_limited"
                    UpdateStateKind.APK_UNAVAILABLE -> "app_info_update_status_apk_unavailable"
                    UpdateStateKind.INCOMPATIBLE_UPDATE -> "app_info_update_status_incompatible"
                    else -> "app_info_update_status_network_error"
                }
                val shortLabel = when (effectiveStatus) {
                    UpdateStateKind.RATE_LIMITED -> "Update service busy"
                    UpdateStateKind.APK_UNAVAILABLE -> "Update unavailable"
                    UpdateStateKind.INCOMPATIBLE_UPDATE -> "Incompatible update"
                    else -> "Unable to check updates"
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp)
                        .testTag(statusTag),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = shortLabel,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = statusTint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    if (updateUiState.canRetry) {
                        Text(
                            text = "Retry",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = accentColor,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(onClick = onCheckForUpdate)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                .testTag("app_info_update_retry_btn")
                        )
                    }
                }
            }

            UpdateStateKind.IDLE, UpdateStateKind.CHECKING -> Unit
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(0.5.dp)
                .background(separatorColor)
        )

        // 3. Compact Action Row: [Check Updates] [What's New]
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            if (isCheckingUpdate || effectiveStatus == UpdateStateKind.CHECKING) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 32.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(softActionSurface)
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                        .testTag("app_info_update_status_checking"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(11.dp),
                        strokeWidth = 1.6.dp,
                        color = accentColor
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Checking...",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = c.textSecondary,
                        maxLines = 1
                    )
                }
            } else {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 32.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(softActionSurface)
                        .clickable(onClick = onCheckForUpdate)
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                        .testTag("app_info_check_updates_btn"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SystemUpdate,
                        contentDescription = "Check for Updates",
                        tint = accentColor,
                        modifier = Modifier.size(13.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "Check Updates",
                        color = c.textPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 32.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(softActionSurface)
                    .clickable {
                        showReleaseHistoryDialog = true
                        onRefreshReleaseNotes()
                    }
                    .padding(horizontal = 8.dp, vertical = 6.dp)
                    .testTag("app_info_changelog_btn"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.History,
                    contentDescription = "What's New",
                    tint = accentColor,
                    modifier = Modifier.size(13.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = "What's New",
                    color = c.textPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // 4. Compact Expandable Update Settings ▼ + Reset Defaults
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 30.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(softActionSurface)
                    .clickable { showUpdateSettingsExpanded = !showUpdateSettingsExpanded }
                    .padding(horizontal = 9.dp, vertical = 5.dp)
                    .testTag("app_info_update_settings_toggle"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Settings,
                        contentDescription = "Update Settings",
                        tint = c.textSecondary,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = "Update Settings",
                        color = c.textPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = if (showUpdateSettingsExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (showUpdateSettingsExpanded) "Collapse update settings" else "Expand update settings",
                    tint = c.textMuted,
                    modifier = Modifier.size(15.dp)
                )
            }

            Row(
                modifier = Modifier
                    .defaultMinSize(minHeight = 30.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(c.error.copy(alpha = if (c.isDark) 0.12f else 0.08f))
                    .clickable(onClick = onRequestResetDefaults)
                    .padding(horizontal = 9.dp, vertical = 5.dp)
                    .testTag("app_info_reset_defaults_btn"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Restore,
                    contentDescription = "Reset Defaults",
                    tint = c.error,
                    modifier = Modifier.size(12.dp)
                )
                Text(
                    text = "Reset Defaults",
                    color = c.error,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1
                )
            }
        }

        // Compact Expandable Update Preferences (switches + short labels only, zero technical metadata)
        AnimatedVisibility(visible = showUpdateSettingsExpanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(softActionSurface)
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .testTag("app_info_update_settings_panel"),
                verticalArrangement = Arrangement.spacedBy(1.dp)
            ) {
                UpdateSettingSwitchRow(
                    title = "Automatic update checks",
                    checked = updatePreferences.autoCheckEnabled,
                    enabled = onAutoCheckChange != null,
                    accent = accentColor,
                    testTag = "update_setting_auto_check",
                    onCheckedChange = { onAutoCheckChange?.invoke(it) }
                )
                UpdateSettingSwitchRow(
                    title = "Auto-download updates",
                    checked = updatePreferences.autoDownloadEnabled,
                    enabled = onAutoDownloadChange != null,
                    accent = accentColor,
                    testTag = "update_setting_auto_download",
                    onCheckedChange = { onAutoDownloadChange?.invoke(it) }
                )
                UpdateSettingSwitchRow(
                    title = "Wi-Fi only downloads",
                    checked = updatePreferences.wifiOnlyDownload,
                    enabled = onWifiOnlyChange != null,
                    accent = accentColor,
                    testTag = "update_setting_wifi_only",
                    onCheckedChange = { onWifiOnlyChange?.invoke(it) }
                )
                UpdateSettingSwitchRow(
                    title = "Allow mobile data",
                    checked = updatePreferences.allowMobileDataDownload,
                    enabled = onAllowMobileDataChange != null,
                    accent = accentColor,
                    testTag = "update_setting_mobile_data",
                    onCheckedChange = { onAllowMobileDataChange?.invoke(it) }
                )
                UpdateSettingSwitchRow(
                    title = "Update notifications",
                    checked = updatePreferences.backgroundNotificationsEnabled,
                    enabled = onBackgroundNotificationsChange != null,
                    accent = accentColor,
                    testTag = "update_setting_notifications",
                    onCheckedChange = { onBackgroundNotificationsChange?.invoke(it) }
                )

                if (onClearDownloadHistory != null || updateDownloadHistory.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 3.dp)
                            .height(0.5.dp)
                            .background(separatorColor)
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 28.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .clickable { showDownloadHistoryDialog = true }
                            .padding(horizontal = 4.dp, vertical = 4.dp)
                            .testTag("update_settings_history_btn"),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Download History",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = c.textSecondary
                        )
                        Icon(
                            imageVector = Icons.Rounded.ChevronRight,
                            contentDescription = "Download History",
                            tint = c.textMuted,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }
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
            onDismiss = { showReleaseHistoryDialog = false },
            isBetaBuild = allowChannelSwitching
        )
    }

    if (showDownloadHistoryDialog) {
        UpdateDownloadHistoryDialog(
            entries = updateDownloadHistory,
            isStableLocked = isStableLocked,
            onClear = onClearDownloadHistory,
            onDismiss = { showDownloadHistoryDialog = false }
        )
    }
}

@Composable
private fun UpdateSettingSwitchRow(
    title: String,
    checked: Boolean,
    enabled: Boolean,
    accent: Color,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    val c = CtecsTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 32.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            color = c.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
            modifier = Modifier
                .scale(0.74f)
                .testTag(testTag),
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = accent,
                uncheckedThumbColor = c.textMuted,
                uncheckedTrackColor = c.elevatedSurface
            )
        )
    }
}

@Composable
private fun UpdateDownloadHistoryDialog(
    entries: List<UpdateDownloadHistoryEntry>,
    isStableLocked: Boolean,
    onClear: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    val c = CtecsTheme.colors
    val visibleEntries = if (isStableLocked) {
        entries.filter { it.channel.equals("stable", ignoreCase = true) }
    } else {
        entries
    }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = c.surface,
            tonalElevation = 0.dp,
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 420.dp)
                .testTag("update_download_history_dialog")
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Download History",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = c.textPrimary
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close history", tint = c.textSecondary)
                    }
                }

                if (visibleEntries.isEmpty()) {
                    Text(
                        text = "No update downloads recorded yet.",
                        fontSize = 12.sp,
                        color = c.textSecondary,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        visibleEntries.take(15).forEach { entry ->
                            val statusColor = when (entry.status) {
                                UpdateDownloadStatus.COMPLETED -> c.success
                                UpdateDownloadStatus.FAILED,
                                UpdateDownloadStatus.VERIFICATION_FAILED -> c.error
                                UpdateDownloadStatus.CANCELLED,
                                UpdateDownloadStatus.PAUSED -> c.warning
                                else -> c.accent
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(c.secondarySurface)
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = entry.tagName.ifBlank { entry.versionName },
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = c.textPrimary
                                    )
                                    Text(
                                        text = entry.status.label,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = statusColor
                                    )
                                }
                                val detail = buildString {
                                    if (entry.sizeBytes > 0L) append(UpdateFormatUtils.formatBytes(entry.sizeBytes))
                                    if (entry.signatureVerified) {
                                        if (isNotEmpty()) append(" · ")
                                        append("Signed")
                                    }
                                    if (entry.sha256Verified == true) {
                                        if (isNotEmpty()) append(" · ")
                                        append("SHA-256 OK")
                                    }
                                }
                                if (detail.isNotBlank()) {
                                    Text(text = detail, fontSize = 10.sp, color = c.textSecondary)
                                }
                                if (!entry.errorMessage.isNullOrBlank()) {
                                    Text(
                                        text = entry.errorMessage,
                                        fontSize = 10.sp,
                                        color = c.error,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    if (visibleEntries.isNotEmpty() && onClear != null) {
                        TextButton(onClick = onClear) {
                            Text("Clear", color = c.error, fontSize = 12.sp)
                        }
                    }
                    TextButton(onClick = onDismiss) {
                        Text("Close", color = c.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

internal const val CTECS_OFFICIAL_WEBSITE_URL = CtecsWorkerConfig.BASE_URL
internal const val CTECS_SHARE_SUBJECT = "CTECS – Highway Timestamp Camera Pro"
internal const val CTECS_SHARE_MESSAGE =
    "CTECS – Highway Timestamp Camera Pro\n\nExplore and download the official CTECS app:\n\n${CtecsWorkerConfig.BASE_URL}"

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
    Row(
        modifier = modifier
            .defaultMinSize(minHeight = 28.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(c.accent.copy(alpha = if (c.isDark) 0.14f else 0.10f))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 4.dp)
            .testTag("app_info_share_app_btn"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.Share,
            contentDescription = "Share App",
            tint = c.accent,
            modifier = Modifier.size(12.dp)
        )
        Text(
            text = "Share",
            color = c.accent,
            fontSize = 10.5.sp,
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
