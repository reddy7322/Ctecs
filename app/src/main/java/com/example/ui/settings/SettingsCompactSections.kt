package com.example.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Gavel
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.community.WhatsAppCommunityInvitationManager
import com.example.legal.TermsAcceptanceState
import com.example.legal.TermsOfUseManager
import com.example.ui.community.SmallWhatsAppIcon
import com.example.ui.guide.guideAnchor
import com.example.ui.legal.FullTermsOfUseDialog
import com.example.ui.legal.PermissionsInformationDialog
import com.example.ui.legal.PrivacyNoticeDialog
import com.example.ui.legal.ThirdPartyServicesDialog
import com.example.ui.theme.CtecsTheme

private val WhatsAppGreen = Color(0xFF25D366)

/**
 * Compact expandable "Legal & Privacy" section inside Settings.
 *
 * Exposes:
 * - Terms of Use (complete scrollable 15-section document, review-only)
 * - Privacy Notice
 * - Permissions Information (with OS status & link to Android App Settings)
 * - Third-Party Services
 * - Accepted Terms Version (version + formatted date/time)
 */
@Composable
fun SettingsLegalAndPrivacySection(
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    termsAcceptanceState: TermsAcceptanceState,
    analyticsLocationConsent: Boolean,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    var showTermsDialog by remember { mutableStateOf(false) }
    var showPrivacyDialog by remember { mutableStateOf(false) }
    var showPermissionsDialog by remember { mutableStateOf(false) }
    var showThirdPartyDialog by remember { mutableStateOf(false) }

    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(durationMillis = 170, easing = FastOutSlowInEasing),
        label = "settings_legal_arrow"
    )

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 42.dp)
                .background(c.background)
                .clickable(onClick = onToggleExpanded)
                .padding(horizontal = 14.dp, vertical = 8.dp)
                .testTag("settings_category_legal_privacy"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.Gavel,
                contentDescription = null,
                tint = c.accent,
                modifier = Modifier.size(17.dp)
            )
            Text(
                text = "Legal & Privacy",
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = c.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = Icons.Default.KeyboardArrowDown,
                contentDescription = if (expanded) "Collapse Legal & Privacy" else "Expand Legal & Privacy",
                tint = c.textMuted,
                modifier = Modifier
                    .size(17.dp)
                    .rotate(arrowRotation)
            )
        }

        AnimatedVisibility(
            visible = expanded,
            enter = fadeIn(tween(140)) + expandVertically(tween(170)),
            exit = fadeOut(tween(110)) + shrinkVertically(tween(140))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(c.background)
            ) {
                LegalCompactRow(
                    icon = Icons.Outlined.Description,
                    title = "Terms of Use",
                    trailingText = "v${TermsOfUseManager.CURRENT_TERMS_VERSION}",
                    onClick = { showTermsDialog = true },
                    tag = "settings_legal_terms_row"
                )
                LegalCompactRow(
                    icon = Icons.Outlined.PrivacyTip,
                    title = "Privacy Notice",
                    onClick = { showPrivacyDialog = true },
                    tag = "settings_legal_privacy_row"
                )
                LegalCompactRow(
                    icon = Icons.Outlined.Security,
                    title = "Permissions Information",
                    onClick = { showPermissionsDialog = true },
                    tag = "settings_legal_permissions_row"
                )
                LegalCompactRow(
                    icon = Icons.Outlined.Public,
                    title = "Third-Party Services",
                    onClick = { showThirdPartyDialog = true },
                    tag = "settings_legal_third_party_row"
                )
                // Accepted Terms Version read-only info row
                HorizontalDivider(
                    thickness = 0.75.dp,
                    color = c.subtleSeparator,
                    modifier = Modifier.padding(start = 40.dp, end = 14.dp)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 38.dp)
                        .padding(start = 40.dp, end = 14.dp, top = 6.dp, bottom = 7.dp)
                        .testTag("settings_legal_accepted_version_row"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.VerifiedUser,
                        contentDescription = null,
                        tint = c.accent,
                        modifier = Modifier.size(15.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Accepted Terms Version",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = c.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val versionSummary = if (termsAcceptanceState.isAccepted && termsAcceptanceState.acceptedVersion != null) {
                            "v${termsAcceptanceState.acceptedVersion} • ${TermsOfUseManager.formatAcceptedDateTime(termsAcceptanceState.acceptedAtMs)}"
                        } else {
                            "Not yet accepted"
                        }
                        Text(
                            text = versionSummary,
                            fontSize = 10.5.sp,
                            color = c.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("settings_legal_accepted_version_value")
                        )
                    }
                }
            }
        }

        HorizontalDivider(thickness = 0.75.dp, color = c.subtleSeparator)
    }

    if (showTermsDialog) {
        FullTermsOfUseDialog(
            acceptanceState = termsAcceptanceState,
            onDismiss = { showTermsDialog = false }
        )
    }
    if (showPrivacyDialog) {
        PrivacyNoticeDialog(
            analyticsLocationConsent = analyticsLocationConsent,
            onDismiss = { showPrivacyDialog = false }
        )
    }
    if (showPermissionsDialog) {
        PermissionsInformationDialog(
            analyticsLocationConsent = analyticsLocationConsent,
            onDismiss = { showPermissionsDialog = false }
        )
    }
    if (showThirdPartyDialog) {
        ThirdPartyServicesDialog(
            onDismiss = { showThirdPartyDialog = false }
        )
    }
}

@Composable
private fun LegalCompactRow(
    icon: ImageVector,
    title: String,
    trailingText: String? = null,
    onClick: () -> Unit,
    tag: String
) {
    val c = CtecsTheme.colors
    HorizontalDivider(
        thickness = 0.75.dp,
        color = c.subtleSeparator,
        modifier = Modifier.padding(start = 40.dp, end = 14.dp)
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 38.dp)
            .clickable(onClick = onClick)
            .padding(start = 40.dp, end = 14.dp, top = 7.dp, bottom = 7.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = c.accent,
            modifier = Modifier.size(15.dp)
        )
        Text(
            text = title,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            color = c.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (!trailingText.isNullOrBlank()) {
            Text(
                text = trailingText,
                fontSize = 10.5.sp,
                color = c.textMuted,
                maxLines = 1
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = c.textMuted,
            modifier = Modifier.size(16.dp)
        )
    }
}

/**
 * Compact three-item horizontal information strip positioned directly above the CTECS footer credit:
 * [ Beginner Guide ]  |  [ Approx. Location ]  |  [ Community ]
 *
 * Preserves existing Beginner Guide navigation, optional Approximate Location Analytics consent &
 * revocation dialog, and WhatsApp Community invitation + daily toggle without duplicating cards.
 */
@Composable
fun SettingsCompactBottomInfoStrip(
    guideCompletedSteps: Int,
    guideTotalSteps: Int,
    onOpenBeginnerGuide: () -> Unit,
    analyticsLocationConsent: Boolean,
    onToggleAnalyticsLocationConsent: (Boolean) -> Unit,
    dailyWhatsAppInviteEnabled: Boolean,
    onToggleDailyWhatsAppInvite: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    val context = LocalContext.current
    var showApproxLocationDialog by remember { mutableStateOf(false) }
    var showCommunityDialog by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = c.surface,
        border = BorderStroke(0.75.dp, c.subtleSeparator),
        tonalElevation = 0.dp,
        modifier = modifier
            .fillMaxWidth()
            .testTag("settings_compact_bottom_info_strip")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 1. Beginner Guide
            CompactStripCell(
                label = "Beginner Guide",
                statusText = if (guideTotalSteps > 0) "$guideCompletedSteps/$guideTotalSteps" else "Guide",
                statusColor = c.textMuted,
                isActive = guideTotalSteps > 0 && guideCompletedSteps >= guideTotalSteps,
                icon = {
                    Icon(
                        imageVector = Icons.Outlined.School,
                        contentDescription = "Beginner Guide",
                        tint = c.accent,
                        modifier = Modifier.size(16.dp)
                    )
                },
                onClick = onOpenBeginnerGuide,
                modifier = Modifier
                    .weight(1f)
                    .guideAnchor("settings_beginner_guide_card")
                    .testTag("settings_beginner_guide_card")
            )

            Box(
                modifier = Modifier
                    .width(0.75.dp)
                    .height(34.dp)
                    .background(c.subtleSeparator)
            )

            // 2. Approximate Location Analytics
            CompactStripCell(
                label = "Approx. Location",
                statusText = if (analyticsLocationConsent) "ON" else "OFF",
                statusColor = if (analyticsLocationConsent) c.accent else c.textMuted,
                isActive = analyticsLocationConsent,
                icon = {
                    Icon(
                        imageVector = Icons.Outlined.LocationOn,
                        contentDescription = "Approximate Location",
                        tint = if (analyticsLocationConsent) c.accent else c.textSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                },
                onClick = { showApproxLocationDialog = true },
                modifier = Modifier
                    .weight(1f)
                    .testTag("settings_analytics_location_privacy_card")
            )

            Box(
                modifier = Modifier
                    .width(0.75.dp)
                    .height(34.dp)
                    .background(c.subtleSeparator)
            )

            // 3. Community Invitation
            CompactStripCell(
                label = "Community",
                statusText = if (dailyWhatsAppInviteEnabled) "Daily ON" else "WhatsApp",
                statusColor = if (dailyWhatsAppInviteEnabled) WhatsAppGreen else c.textMuted,
                isActive = dailyWhatsAppInviteEnabled,
                icon = {
                    SmallWhatsAppIcon(
                        tint = WhatsAppGreen,
                        size = 15.dp
                    )
                },
                onClick = { showCommunityDialog = true },
                modifier = Modifier
                    .weight(1f)
                    .testTag("settings_whatsapp_community_row")
            )
        }
    }

    if (showApproxLocationDialog) {
        ApproximateLocationControlDialog(
            enabled = analyticsLocationConsent,
            onToggle = onToggleAnalyticsLocationConsent,
            onDismiss = { showApproxLocationDialog = false }
        )
    }

    if (showCommunityDialog) {
        CommunityInvitationControlDialog(
            dailyInviteEnabled = dailyWhatsAppInviteEnabled,
            onToggleDailyInvite = onToggleDailyWhatsAppInvite,
            onJoinGroup = {
                showCommunityDialog = false
                WhatsAppCommunityInvitationManager.openWhatsAppGroupInvite(context)
            },
            onDismiss = { showCommunityDialog = false }
        )
    }
}

@Composable
private fun CompactStripCell(
    label: String,
    statusText: String,
    statusColor: Color,
    isActive: Boolean,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val c = CtecsTheme.colors
    Column(
        modifier = modifier
            .defaultMinSize(minHeight = 52.dp)
            .clip(RoundedCornerShape(9.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        icon()
        Text(
            text = label,
            color = c.textPrimary,
            fontSize = 10.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            if (isActive) {
                Box(
                    modifier = Modifier
                        .size(4.5.dp)
                        .clip(CircleShape)
                        .background(statusColor)
                )
            }
            Text(
                text = statusText,
                color = statusColor,
                fontSize = 9.5.sp,
                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ApproximateLocationControlDialog(
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val c = CtecsTheme.colors
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = c.surface,
            border = BorderStroke(1.dp, c.subtleSeparator),
            tonalElevation = 0.dp,
            modifier = Modifier
                .padding(horizontal = 24.dp)
                .widthIn(max = 360.dp)
                .fillMaxWidth()
                .testTag("settings_approx_location_dialog")
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.LocationOn,
                            contentDescription = null,
                            tint = c.accent,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Approximate Location",
                            color = c.textPrimary,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close",
                            tint = c.textSecondary,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }

                Text(
                    text = "Optional foreground city/region analytics only. Coordinates are rounded coarsely (~1.1 km) and never collected in the background. Revoking immediately clears saved analytics location records.",
                    color = c.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(c.secondarySurface)
                        .clickable { onToggle(!enabled) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = "Approximate Location Analytics",
                            color = c.textPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (enabled) "Enabled (foreground city/region)" else "Disabled",
                            color = if (enabled) c.accent else c.textMuted,
                            fontSize = 11.sp
                        )
                    }
                    Switch(
                        checked = enabled,
                        onCheckedChange = onToggle,
                        modifier = Modifier.testTag("switch_analytics_location_consent"),
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = c.onAccent,
                            checkedTrackColor = c.accent,
                            uncheckedThumbColor = c.textMuted,
                            uncheckedTrackColor = c.surface,
                            uncheckedBorderColor = c.subtleSeparator
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun CommunityInvitationControlDialog(
    dailyInviteEnabled: Boolean,
    onToggleDailyInvite: (Boolean) -> Unit,
    onJoinGroup: () -> Unit,
    onDismiss: () -> Unit
) {
    val c = CtecsTheme.colors
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = c.surface,
            border = BorderStroke(1.dp, c.subtleSeparator),
            tonalElevation = 0.dp,
            modifier = Modifier
                .padding(horizontal = 24.dp)
                .widthIn(max = 360.dp)
                .fillMaxWidth()
                .testTag("settings_community_invitation_dialog")
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        SmallWhatsAppIcon(tint = WhatsAppGreen, size = 18.dp)
                        Text(
                            text = "CTECS Community",
                            color = c.textPrimary,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(30.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close",
                            tint = c.textSecondary,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }

                Text(
                    text = "Join the CTECS WhatsApp Community for app updates, new features, field tips, and support.",
                    color = c.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(c.secondarySurface)
                        .clickable { onToggleDailyInvite(!dailyInviteEnabled) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = "Show Daily Invitation",
                            color = c.textPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Once-daily community reminder on startup",
                            color = c.textMuted,
                            fontSize = 11.sp
                        )
                    }
                    Switch(
                        checked = dailyInviteEnabled,
                        onCheckedChange = onToggleDailyInvite,
                        modifier = Modifier.testTag("settings_whatsapp_daily_invitation_switch"),
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = WhatsAppGreen,
                            uncheckedThumbColor = c.textMuted,
                            uncheckedTrackColor = c.surface,
                            uncheckedBorderColor = c.subtleSeparator
                        )
                    )
                }

                Button(
                    onClick = onJoinGroup,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = WhatsAppGreen,
                        contentColor = Color.White
                    ),
                    elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(38.dp)
                        .testTag("settings_community_join_btn")
                ) {
                    Text(
                        text = "Join WhatsApp Group",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}
