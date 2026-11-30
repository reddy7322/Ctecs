package com.example.ui.update

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.Stars
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.BuildConfig
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.rememberDialogColors
import com.example.update.AppReleaseInfo
import com.example.update.WhatsNewFeature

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
    val isBetaUpdate = releaseInfo.isBeta ||
        releaseInfo.channel.equals("beta", ignoreCase = true) ||
        releaseInfo.tagName.contains("beta", ignoreCase = true)
    val accentColor = if (isBetaUpdate) c.warning else c.accent
    val cleanReleaseNotes = com.example.update.ReleaseNotesSanitizer.sanitize(releaseInfo.releaseNotes)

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
                            text = cleanReleaseNotes,
                            fontSize = 12.sp,
                            color = dialogColors.textColor,
                            lineHeight = 16.sp,
                            modifier = Modifier.testTag("update_dialog_release_notes")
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
                Text(if (isDownloading) "Downloading..." else "Update Now")
            }
        },
        dismissButton = {
            if (!isDownloading) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("later_update_button")
                ) {
                    Text("Later", color = dialogColors.textSecondaryColor)
                }
            }
        }
    )
}

@Composable
fun WhatsNewDialog(
    versionName: String,
    features: List<WhatsNewFeature>,
    onDismiss: () -> Unit,
    channel: com.example.update.AppReleaseChannel = com.example.update.AppReleaseChannel.current(),
    releaseDate: String? = null
) {
    val dialogColors = rememberDialogColors()
    val c = CtecsTheme.colors
    val isBetaChannel = channel == com.example.update.AppReleaseChannel.BETA ||
        versionName.contains("beta", ignoreCase = true)
    val resolvedChannel = if (isBetaChannel) {
        com.example.update.AppReleaseChannel.BETA
    } else {
        com.example.update.AppReleaseChannel.STABLE
    }
    val channelBadgeColor = if (isBetaChannel) c.warning else c.accent
    val channelTitle = if (isBetaChannel) "What's New – Beta Update" else "What's New – Stable Update"
    val channelHeader = if (isBetaChannel) "CTECS Beta – Latest Release" else "CTECS Stable – Latest Release"
    val effectiveDate = releaseDate?.takeIf { it.isNotBlank() }
        ?: com.example.update.WhatsNewManager.getLatestReleaseDateForChannel(resolvedChannel)

    val sourceFeatures = if (features.isNotEmpty()) {
        features
    } else {
        com.example.update.WhatsNewManager.getLatestFeaturesForChannel(resolvedChannel)
    }

    val displayFeatures = sourceFeatures.map { feature ->
        feature.copy(
            title = com.example.update.ReleaseNotesSanitizer.sanitize(feature.title, fallback = feature.title),
            description = if (feature.description.isBlank()) "" else com.example.update.ReleaseNotesSanitizer.sanitize(feature.description, fallback = "")
        )
    }.filter { it.title.isNotBlank() }

    val previousReleases = remember(resolvedChannel, versionName) {
        com.example.update.WhatsNewManager.getPreviousReleasesForChannel(
            channel = resolvedChannel,
            excludeVersionName = versionName
        )
    }
    var showPreviousReleases by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = dialogColors.shape,
        containerColor = dialogColors.containerColor,
        tonalElevation = 0.dp,
        icon = {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(channelBadgeColor.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.NewReleases,
                    contentDescription = null,
                    tint = channelBadgeColor,
                    modifier = Modifier.size(26.dp)
                )
            }
        },
        title = {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = channelTitle,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    color = dialogColors.titleColor
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = channelHeader,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.sp,
                    color = channelBadgeColor,
                    modifier = Modifier.testTag("whats_new_channel_header")
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = channelBadgeColor.copy(alpha = 0.14f)
                    ) {
                        Text(
                            text = if (isBetaChannel) "BETA" else "STABLE",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Black,
                            color = channelBadgeColor,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Text(
                        text = "Version $versionName • $effectiveDate",
                        fontSize = 11.5.sp,
                        color = dialogColors.textSecondaryColor,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.testTag("whats_new_version_date")
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                displayFeatures.forEach { feature ->
                    WhatsNewSimplifiedRow(feature = feature, dialogColors = dialogColors)
                }

                if (previousReleases.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    TextButton(
                        onClick = { showPreviousReleases = !showPreviousReleases },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("whats_new_previous_releases_toggle")
                    ) {
                        Text(
                            text = if (showPreviousReleases) "Hide Previous Releases" else "Previous Releases (${previousReleases.size})",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = channelBadgeColor
                        )
                    }
                    if (showPreviousReleases) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("whats_new_previous_releases_list"),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            previousReleases.forEach { entry ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = dialogColors.surfaceColor,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            text = "v${entry.versionName} • ${entry.releaseDate}",
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = dialogColors.titleColor
                                        )
                                        entry.highlights.forEach { h ->
                                            val cleanTitle = com.example.update.ReleaseNotesSanitizer.sanitize(h.title, fallback = h.title)
                                            val cleanDesc = if (h.description.isBlank()) "" else com.example.update.ReleaseNotesSanitizer.sanitize(h.description, fallback = "")
                                            Text(
                                                text = if (cleanDesc.isNotBlank()) "• $cleanTitle: $cleanDesc" else "• $cleanTitle",
                                                fontSize = 11.5.sp,
                                                color = dialogColors.textSecondaryColor,
                                                lineHeight = 15.sp
                                            )
                                        }
                                    }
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
fun WhatsNewSimplifiedRow(
    feature: WhatsNewFeature,
    dialogColors: com.example.ui.theme.DialogThemeTokens
) {
    val c = CtecsTheme.colors
    val isFix = feature.category.equals("FIX", ignoreCase = true) ||
        feature.title.contains("Fix", ignoreCase = true) ||
        feature.title.contains("Bug", ignoreCase = true)
    val (icon, iconColor) = if (isFix) {
        Pair(Icons.Default.Build, c.success)
    } else {
        Pair(Icons.Default.Stars, c.accent)
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = dialogColors.surfaceColor,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(iconColor.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconColor,
                    modifier = Modifier.size(17.dp)
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = feature.title,
                    fontWeight = if (feature.description.isBlank()) FontWeight.SemiBold else FontWeight.Bold,
                    fontSize = 13.5.sp,
                    color = dialogColors.titleColor
                )
                if (feature.description.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = feature.description,
                        fontSize = 12.sp,
                        color = dialogColors.textSecondaryColor,
                        lineHeight = 16.sp
                    )
                }
            }
        }
    }
}
