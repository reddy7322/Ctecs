package com.example.ui.legal

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Gavel
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.example.legal.TermsAcceptanceState
import com.example.legal.TermsOfUseManager
import com.example.ui.theme.CtecsTheme

private val AmoledBackdrop = Color(0xFF000000)
private val AmoledCardSurface = Color(0xFF0A0F18)
private val AmoledCardElevated = Color(0xFF101827)
private val AmoledBorderSubtle = Color(0xFF1D2B42)
private val CtecsBlueAccent = Color(0xFF2563EB)
private val CtecsBlueBright = Color(0xFF38BDF8)
private val TextLightPrimary = Color(0xFFF8FAFC)
private val TextLightSecondary = Color(0xFFCBD5E1)
private val TextLightMuted = Color(0xFF94A3B8)

/**
 * First-Time Launch Disclaimer & Terms of Use Gate.
 *
 * Displayed before entering the Home Page on first launch (or when material Terms version changes).
 * Visual design: AMOLED black backdrop, CTECS blue accent, compact rounded container, smooth fade-in.
 * Contains ONLY:
 * 1. CTECS logo, Welcome title & subtitle
 * 2. Short disclaimer
 * 3. View Full Terms link
 * 4. Agreement checkbox
 * 5. Accept & Continue primary button (disabled until checkbox checked)
 * 6. Exit App secondary option
 *
 * Pressing Back or tapping outside NEVER counts as acceptance.
 */
@Composable
fun FirstLaunchTermsGateScreen(
    acceptanceState: TermsAcceptanceState,
    requiredVersion: String = TermsOfUseManager.CURRENT_TERMS_VERSION,
    onAcceptAndContinue: () -> Unit,
    onExitApp: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var agreed by remember { mutableStateOf(false) }
    var showFullTerms by remember { mutableStateOf(false) }
    var entered by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        entered = true
    }

    val cardAlpha by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
        label = "terms_gate_alpha"
    )
    val cardScale by animateFloatAsState(
        targetValue = if (entered) 1f else 0.96f,
        animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
        label = "terms_gate_scale"
    )

    // Back press closes full terms if open, otherwise never silently accepts
    BackHandler(enabled = true) {
        if (showFullTerms) {
            showFullTerms = false
        }
    }

    val appLogo = rememberAppIconBitmap(context)
    val isVersionUpdate = acceptanceState.isMaterialUpdateRequired(requiredVersion)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(AmoledBackdrop)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 16.dp)
            .testTag("first_launch_terms_screen"),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 400.dp)
                .alpha(cardAlpha)
                .scale(cardScale)
                .clip(RoundedCornerShape(20.dp))
                .background(AmoledCardSurface)
                .border(1.dp, AmoledBorderSubtle, RoundedCornerShape(20.dp))
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 20.dp)
                .testTag("first_launch_terms_card"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. CTECS Application Logo + Title + Subtitle
            if (appLogo != null) {
                Image(
                    bitmap = appLogo,
                    contentDescription = "CTECS logo",
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .testTag("terms_welcome_logo")
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(CtecsBlueAccent.copy(alpha = 0.18f))
                        .border(1.dp, CtecsBlueBright.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                        .testTag("terms_welcome_logo"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "CT",
                        color = CtecsBlueBright,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = TermsOfUseManager.WELCOME_TITLE,
                    color = TextLightPrimary,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("terms_welcome_title")
                )
                Text(
                    text = TermsOfUseManager.WELCOME_SUBTITLE,
                    color = CtecsBlueBright,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("terms_welcome_subtitle")
                )
                if (isVersionUpdate) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Updated Terms of Use (v$requiredVersion) require review",
                        color = Color(0xFFFBBF24),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.testTag("terms_updated_notice")
                    )
                }
            }

            HorizontalDivider(thickness = 0.75.dp, color = AmoledBorderSubtle)

            // 2. Short Disclaimer
            Text(
                text = TermsOfUseManager.SHORT_DISCLAIMER,
                color = TextLightSecondary,
                fontSize = 12.5.sp,
                lineHeight = 18.5.sp,
                textAlign = TextAlign.Start,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("terms_short_disclaimer")
            )

            // 3. View Full Terms link
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button) { showFullTerms = true }
                    .padding(horizontal = 8.dp, vertical = 5.dp)
                    .testTag("terms_view_full_button"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.Description,
                    contentDescription = null,
                    tint = CtecsBlueBright,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = "View Full Terms",
                    color = CtecsBlueBright,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    textDecoration = TextDecoration.Underline
                )
            }

            HorizontalDivider(thickness = 0.75.dp, color = AmoledBorderSubtle)

            // 4. Agreement Checkbox
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(AmoledCardElevated)
                    .border(
                        width = 1.dp,
                        color = if (agreed) CtecsBlueAccent.copy(alpha = 0.75f) else AmoledBorderSubtle,
                        shape = RoundedCornerShape(10.dp)
                    )
                    .clickable(role = Role.Checkbox) { agreed = !agreed }
                    .padding(horizontal = 10.dp, vertical = 8.dp)
                    .testTag("terms_agreement_row"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Checkbox(
                    checked = agreed,
                    onCheckedChange = { agreed = it },
                    colors = CheckboxDefaults.colors(
                        checkedColor = CtecsBlueAccent,
                        uncheckedColor = TextLightMuted,
                        checkmarkColor = Color.White
                    ),
                    modifier = Modifier
                        .size(22.dp)
                        .testTag("terms_agreement_checkbox")
                )
                Text(
                    text = TermsOfUseManager.AGREEMENT_CHECKBOX_LABEL,
                    color = TextLightPrimary,
                    fontSize = 12.sp,
                    lineHeight = 16.5.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f)
                )
            }

            // 5. Primary Accept & Continue Button (disabled until checkbox is checked)
            Button(
                onClick = {
                    if (agreed) {
                        onAcceptAndContinue()
                    }
                },
                enabled = agreed,
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = CtecsBlueAccent,
                    contentColor = Color.White,
                    disabledContainerColor = Color(0xFF172236),
                    disabledContentColor = Color(0xFF64748B)
                ),
                elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .testTag("terms_accept_continue_button")
            ) {
                Text(
                    text = "Accept & Continue",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            // 6. Secondary Exit App Action
            TextButton(
                onClick = onExitApp,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                modifier = Modifier
                    .defaultMinSize(minHeight = 36.dp)
                    .testTag("terms_exit_app_button")
            ) {
                Text(
                    text = "Exit App",
                    color = TextLightMuted,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }

    if (showFullTerms) {
        FullTermsOfUseDialog(
            acceptanceState = acceptanceState,
            requiredVersion = requiredVersion,
            onDismiss = { showFullTerms = false }
        )
    }
}

/**
 * Full scrollable 15-section Terms of Use document dialog.
 * Reusable from both First-Time Launch Gate and Settings -> Legal & Privacy (review-only).
 */
@Composable
fun FullTermsOfUseDialog(
    acceptanceState: TermsAcceptanceState,
    requiredVersion: String = TermsOfUseManager.CURRENT_TERMS_VERSION,
    onDismiss: () -> Unit
) {
    val c = CtecsTheme.colors
    val bgColor = if (c.isDark) AmoledCardSurface else c.surface
    val cardInner = if (c.isDark) AmoledCardElevated else c.secondarySurface
    val borderCol = if (c.isDark) AmoledBorderSubtle else c.subtleSeparator
    val accentCol = if (c.isDark) CtecsBlueBright else c.accent

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xD9000000))
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 14.dp, vertical = 18.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 560.dp)
                    .heightIn(max = 680.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(bgColor)
                    .border(1.dp, borderCol, RoundedCornerShape(18.dp))
                    .testTag("full_terms_document_dialog")
            ) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Gavel,
                            contentDescription = null,
                            tint = accentCol,
                            modifier = Modifier.size(18.dp)
                        )
                        Column {
                            Text(
                                text = TermsOfUseManager.FULL_TERMS_TITLE,
                                color = c.textPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val subtitle = if (acceptanceState.isAccepted && acceptanceState.acceptedVersion != null) {
                                "${TermsOfUseManager.FULL_TERMS_BRAND_NAME} • v$requiredVersion • Accepted ${TermsOfUseManager.formatAcceptedDateTime(acceptanceState.acceptedAtMs)}"
                            } else {
                                "${TermsOfUseManager.FULL_TERMS_BRAND_NAME} • Version $requiredVersion"
                            }
                            Text(
                                text = subtitle,
                                color = c.textMuted,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("full_terms_brand_subtitle")
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("full_terms_close_icon")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close Terms",
                            tint = c.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                HorizontalDivider(thickness = 0.75.dp, color = borderCol)

                // Scrollable 15 Sections
                LazyColumn(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .fillMaxWidth()
                        .testTag("full_terms_scroll_list"),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(
                        items = TermsOfUseManager.FULL_TERMS_SECTIONS,
                        key = { it.number }
                    ) { section ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(11.dp))
                                .background(cardInner)
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                                .testTag("terms_section_${section.number}"),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Text(
                                text = "${section.number}. ${section.title}",
                                color = accentCol,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                            section.paragraphs.forEach { para ->
                                Text(
                                    text = para,
                                    color = c.textSecondary,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp
                                )
                            }
                            section.bullets.forEach { bullet ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "•",
                                        color = accentCol,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = bullet,
                                        color = c.textSecondary,
                                        fontSize = 12.sp,
                                        lineHeight = 17.sp,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(thickness = 0.75.dp, color = borderCol)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    Button(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = c.accent,
                            contentColor = c.onAccent
                        ),
                        elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp),
                        modifier = Modifier
                            .height(38.dp)
                            .testTag("full_terms_close_button")
                    ) {
                        Text(
                            text = "Close",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

/**
 * Privacy Notice dialog opened from Settings -> Legal & Privacy.
 */
@Composable
fun PrivacyNoticeDialog(
    analyticsLocationConsent: Boolean,
    onDismiss: () -> Unit
) {
    val c = CtecsTheme.colors
    val bgColor = if (c.isDark) AmoledCardSurface else c.surface
    val cardInner = if (c.isDark) AmoledCardElevated else c.secondarySurface
    val borderCol = if (c.isDark) AmoledBorderSubtle else c.subtleSeparator
    val accentCol = if (c.isDark) CtecsBlueBright else c.accent

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xD9000000))
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 20.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 500.dp)
                    .heightIn(max = 620.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(bgColor)
                    .border(1.dp, borderCol, RoundedCornerShape(18.dp))
                    .testTag("privacy_notice_dialog")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.PrivacyTip,
                            contentDescription = null,
                            tint = accentCol,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Privacy Notice",
                            color = c.textPrimary,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close",
                            tint = c.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                HorizontalDivider(thickness = 0.75.dp, color = borderCol)
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    TermsOfUseManager.PRIVACY_NOTICE_POINTS.forEach { (heading, body) ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(cardInner)
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = heading,
                                color = accentCol,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = body,
                                color = c.textSecondary,
                                fontSize = 11.5.sp,
                                lineHeight = 16.5.sp
                            )
                        }
                    }
                    Text(
                        text = "Approximate Location Analytics is currently ${if (analyticsLocationConsent) "ENABLED" else "DISABLED"}. You can change or revoke it anytime in Settings.",
                        color = c.textMuted,
                        fontSize = 11.sp,
                        lineHeight = 15.5.sp
                    )
                }
                HorizontalDivider(thickness = 0.75.dp, color = borderCol)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    Button(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                        elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp),
                        modifier = Modifier.height(36.dp)
                    ) {
                        Text("Close", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

/**
 * Permissions Information dialog opened from Settings -> Legal & Privacy.
 * Explains every permission transparently, displays current OS grant state, and provides
 * direct access to Android App Settings so users can grant or revoke permissions anytime.
 */
@Composable
fun PermissionsInformationDialog(
    analyticsLocationConsent: Boolean,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val c = CtecsTheme.colors
    val bgColor = if (c.isDark) AmoledCardSurface else c.surface
    val cardInner = if (c.isDark) AmoledCardElevated else c.secondarySurface
    val borderCol = if (c.isDark) AmoledBorderSubtle else c.subtleSeparator
    val accentCol = if (c.isDark) CtecsBlueBright else c.accent

    val cameraGranted = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.CAMERA
    ) == PackageManager.PERMISSION_GRANTED
    val fineLocationGranted = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.ACCESS_FINE_LOCATION
    ) == PackageManager.PERMISSION_GRANTED
    val coarseLocationGranted = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.ACCESS_COARSE_LOCATION
    ) == PackageManager.PERMISSION_GRANTED

    val locationStatusText = when {
        fineLocationGranted -> "Precise Granted"
        coarseLocationGranted -> "Approximate Granted"
        else -> "Not Granted"
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xD9000000))
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 20.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 500.dp)
                    .heightIn(max = 620.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(bgColor)
                    .border(1.dp, borderCol, RoundedCornerShape(18.dp))
                    .testTag("permissions_info_dialog")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Security,
                            contentDescription = null,
                            tint = accentCol,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Permissions Information",
                            color = c.textPrimary,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    IconButton(onClick = onDismiss, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close",
                            tint = c.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                HorizontalDivider(thickness = 0.75.dp, color = borderCol)
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    Text(
                        text = "Accepting Terms of Use does not grant Android permissions automatically. Permissions are requested only when you use a feature that needs them, and denying an optional permission never blocks unrelated features.",
                        color = c.textSecondary,
                        fontSize = 11.5.sp,
                        lineHeight = 16.5.sp
                    )
                    PermissionStatusCard(
                        title = "Camera",
                        status = if (cameraGranted) "Granted" else "Not Granted",
                        isGranted = cameraGranted,
                        description = "Requested when you open Camera or capture site photographs for weather and project reports.",
                        cardColor = cardInner,
                        accentColor = accentCol
                    )
                    PermissionStatusCard(
                        title = "Location (Precise / Approximate)",
                        status = locationStatusText,
                        isGranted = fineLocationGranted || coarseLocationGranted,
                        description = "Requested when you use GPS-dependent features such as chainage tracking, route matching, mini-map, weather location, or photo GPS metadata.",
                        cardColor = cardInner,
                        accentColor = accentCol
                    )
                    PermissionStatusCard(
                        title = "Photos & Media Selection",
                        status = "Android Photo Picker",
                        isGranted = true,
                        description = "Uses Android's privacy-preserving Photo Picker and Storage Access Framework so CTECS accesses only items you explicitly select.",
                        cardColor = cardInner,
                        accentColor = accentCol
                    )
                    PermissionStatusCard(
                        title = "Approximate Location Analytics (Optional)",
                        status = if (analyticsLocationConsent) "Enabled" else "Off",
                        isGranted = analyticsLocationConsent,
                        description = "Optional foreground city/region analytics controlled independently in Settings. Revoking clears saved analytics location records.",
                        cardColor = cardInner,
                        accentColor = accentCol
                    )
                }
                HorizontalDivider(thickness = 0.75.dp, color = borderCol)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = { openAndroidAppSettings(context) },
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, borderCol),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier
                            .height(36.dp)
                            .testTag("permissions_open_android_settings_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.OpenInNew,
                            contentDescription = null,
                            tint = accentCol,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text("Android Settings", color = accentCol, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Button(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                        elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp),
                        modifier = Modifier.height(36.dp)
                    ) {
                        Text("Close", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionStatusCard(
    title: String,
    status: String,
    isGranted: Boolean,
    description: String,
    cardColor: Color,
    accentColor: Color
) {
    val c = CtecsTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(cardColor)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = title,
                color = c.textPrimary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = status,
                color = if (isGranted) accentColor else c.textMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
        Text(
            text = description,
            color = c.textSecondary,
            fontSize = 11.5.sp,
            lineHeight = 16.sp
        )
    }
}

/**
 * Third-Party Services dialog opened from Settings -> Legal & Privacy.
 */
@Composable
fun ThirdPartyServicesDialog(
    onDismiss: () -> Unit
) {
    val c = CtecsTheme.colors
    val bgColor = if (c.isDark) AmoledCardSurface else c.surface
    val cardInner = if (c.isDark) AmoledCardElevated else c.secondarySurface
    val borderCol = if (c.isDark) AmoledBorderSubtle else c.subtleSeparator
    val accentCol = if (c.isDark) CtecsBlueBright else c.accent

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xD9000000))
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 20.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 500.dp)
                    .heightIn(max = 600.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(bgColor)
                    .border(1.dp, borderCol, RoundedCornerShape(18.dp))
                    .testTag("third_party_services_dialog")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Third-Party Services",
                        color = c.textPrimary,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(34.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close",
                            tint = c.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                HorizontalDivider(thickness = 0.75.dp, color = borderCol)
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    TermsOfUseManager.THIRD_PARTY_SERVICES_LIST.forEach { (serviceName, detail) ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(cardInner)
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = serviceName,
                                color = accentCol,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = detail,
                                color = c.textSecondary,
                                fontSize = 11.5.sp,
                                lineHeight = 16.5.sp
                            )
                        }
                    }
                }
                HorizontalDivider(thickness = 0.75.dp, color = borderCol)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    Button(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                        elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp),
                        modifier = Modifier.height(36.dp)
                    ) {
                        Text("Close", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

/**
 * Concise contextual rationale dialog displayed right before requesting Location or Camera permission
 * when a user first opens a GPS- or camera-dependent feature.
 * Denying ("Not Now") never blocks unrelated app features.
 */
@Composable
fun ContextualPermissionRationaleDialog(
    title: String,
    message: String,
    isCameraPermission: Boolean = false,
    onContinue: () -> Unit,
    onNotNow: () -> Unit
) {
    val c = CtecsTheme.colors
    val bgColor = if (c.isDark) AmoledCardSurface else c.surface
    val borderCol = if (c.isDark) AmoledBorderSubtle else c.subtleSeparator
    val accentCol = if (c.isDark) CtecsBlueBright else c.accent

    Dialog(
        onDismissRequest = onNotNow,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = bgColor,
            border = BorderStroke(1.dp, borderCol),
            tonalElevation = 0.dp,
            modifier = Modifier
                .padding(horizontal = 24.dp)
                .widthIn(max = 360.dp)
                .fillMaxWidth()
                .testTag("contextual_permission_rationale_dialog")
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(accentCol.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isCameraPermission) Icons.Outlined.PhotoCamera else Icons.Outlined.LocationOn,
                            contentDescription = null,
                            tint = accentCol,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Text(
                        text = title,
                        color = c.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                }

                Text(
                    text = message,
                    color = c.textSecondary,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp
                )

                Text(
                    text = "You can change or revoke permissions anytime in Android Settings.",
                    color = c.textMuted,
                    fontSize = 11.sp,
                    lineHeight = 15.5.sp
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onNotNow,
                        modifier = Modifier.testTag("permission_rationale_not_now_btn")
                    ) {
                        Text("Not Now", color = c.textSecondary, fontSize = 12.5.sp)
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Button(
                        onClick = onContinue,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = c.accent, contentColor = c.onAccent),
                        elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp),
                        modifier = Modifier
                            .height(36.dp)
                            .testTag("permission_rationale_continue_btn")
                    ) {
                        Text("Continue", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun rememberAppIconBitmap(context: Context): ImageBitmap? = remember(context) {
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

fun openAndroidAppSettings(context: Context) {
    try {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    } catch (_: Exception) {
    }
}
