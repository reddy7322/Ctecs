package com.example.ui.admin

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.LocationOff
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.admin.AdminInstallationRecord
import com.example.admin.LocationTrackingPrivacyState
import com.example.ui.theme.CtecsTheme
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

internal data class AdminPalette(
    val isDark: Boolean,
    val background: Color,
    val card: Color,
    val cardElevated: Color,
    val border: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val accent: Color,
    val stableColor: Color,
    val betaColor: Color,
    val success: Color,
    val warning: Color,
    val error: Color
)

@Composable
internal fun rememberAdminPalette(): AdminPalette {
    val isDark = CtecsTheme.colors.isDark
    return remember(isDark) {
        if (isDark) {
            AdminPalette(
                isDark = true,
                background = Color(0xFF000000),
                card = Color(0xFF0C0D10),
                cardElevated = Color(0xFF14161C),
                border = Color(0xFF1F232D),
                textPrimary = Color(0xFFF5F7FA),
                textSecondary = Color(0xFFA7B0C0),
                textMuted = Color(0xFF6F7888),
                accent = Color(0xFF5B8DEF),
                stableColor = Color(0xFF34D399),
                betaColor = Color(0xFFF59E0B),
                success = Color(0xFF22C55E),
                warning = Color(0xFFFBBF24),
                error = Color(0xFFEF4444)
            )
        } else {
            AdminPalette(
                isDark = false,
                background = Color(0xFFF6F7FB),
                card = Color(0xFFFFFFFF),
                cardElevated = Color(0xFFF0F3F9),
                border = Color(0xFFE1E6F0),
                textPrimary = Color(0xFF111827),
                textSecondary = Color(0xFF4B5563),
                textMuted = Color(0xFF6B7280),
                accent = Color(0xFF2563EB),
                stableColor = Color(0xFF059669),
                betaColor = Color(0xFFD97706),
                success = Color(0xFF16A34A),
                warning = Color(0xFFD97706),
                error = Color(0xFFDC2626)
            )
        }
    }
}

internal fun formatAdminTimestamp(iso: String?): String {
    if (iso.isNullOrBlank()) return "—"
    val patterns = listOf(
        "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
        "yyyy-MM-dd'T'HH:mm:ss'Z'",
        "yyyy-MM-dd'T'HH:mm:ss.SSSX",
        "yyyy-MM-dd'T'HH:mm:ssX"
    )
    for (p in patterns) {
        val date = runCatching {
            SimpleDateFormat(p, Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.parse(iso)
        }.getOrNull()
        if (date != null) {
            return SimpleDateFormat("dd MMM yyyy, HH:mm", Locale.getDefault()).format(date)
        }
    }
    return iso.take(19).replace('T', ' ')
}

@Composable
fun AdminPasscodeDialog(
    isLoading: Boolean,
    errorMessage: String?,
    sessionNotice: String?,
    onDismiss: () -> Unit,
    onSubmitPasscode: (String) -> Unit
) {
    val p = rememberAdminPalette()
    var passcode by remember { mutableStateOf("") }
    var showPasscode by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = { if (!isLoading) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = true)
    ) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = p.card,
            border = BorderStroke(1.dp, p.border),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("admin_passcode_dialog")
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = "Restricted access",
                            tint = p.accent,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Administrator Access",
                            color = p.textPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        enabled = !isLoading,
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("admin_passcode_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close",
                            tint = p.textMuted,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Text(
                    text = "Enter your administrator passcode to continue.",
                    color = p.textSecondary,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp
                )

                if (!sessionNotice.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = p.warning.copy(alpha = 0.14f)
                    ) {
                        Text(
                            text = sessionNotice,
                            color = p.warning,
                            fontSize = 11.5.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        )
                    }
                }

                OutlinedTextField(
                    value = passcode,
                    onValueChange = { passcode = it },
                    label = { Text("Passcode", fontSize = 12.sp) },
                    singleLine = true,
                    enabled = !isLoading,
                    visualTransformation = if (showPasscode) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    trailingIcon = {
                        IconButton(
                            onClick = { showPasscode = !showPasscode },
                            modifier = Modifier.testTag("admin_passcode_visibility_toggle")
                        ) {
                            Icon(
                                imageVector = if (showPasscode) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                contentDescription = if (showPasscode) "Hide passcode" else "Show passcode",
                                tint = p.textMuted
                            )
                        }
                    },
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (passcode.isNotBlank() && !isLoading) {
                                onSubmitPasscode(passcode)
                            }
                        }
                    ),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = p.accent,
                        unfocusedBorderColor = p.border,
                        focusedTextColor = p.textPrimary,
                        unfocusedTextColor = p.textPrimary,
                        focusedLabelColor = p.accent,
                        unfocusedLabelColor = p.textMuted
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_passcode_input")
                )

                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage,
                        color = p.error,
                        fontSize = 12.sp,
                        modifier = Modifier.testTag("admin_passcode_error")
                    )

                    if (errorMessage.contains("locked", ignoreCase = true) ||
                        errorMessage.contains("Too many", ignoreCase = true)
                    ) {
                        Surface(
                            color = p.cardElevated,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, p.border),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("admin_lockout_help_card")
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(
                                    text = "Forgot or need to unlock passcode?",
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 11.5.sp,
                                    color = p.accent
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "Wait 15 minutes, or unlock instantly via your Supabase SQL Editor: SELECT public.admin_unlock_account(); or reset with SELECT public.admin_reset_passcode('NewPasscode');",
                                    fontSize = 10.5.sp,
                                    color = p.textMuted
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onDismiss,
                        enabled = !isLoading,
                        modifier = Modifier.testTag("admin_passcode_cancel_button")
                    ) {
                        Text("Cancel", color = p.textSecondary)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = { onSubmitPasscode(passcode) },
                        enabled = passcode.isNotBlank() && !isLoading,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = p.accent,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 44.dp)
                            .testTag("admin_passcode_submit_button")
                    ) {
                        if (isLoading) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Verifying...", fontSize = 13.sp)
                        } else {
                            Text("Unlock", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AdminChangePasscodeDialog(
    isLoading: Boolean,
    errorMessage: String?,
    successMessage: String?,
    onDismiss: () -> Unit,
    onSubmit: (currentPasscode: String, newPasscode: String) -> Unit
) {
    val p = rememberAdminPalette()
    var currentPasscode by remember { mutableStateOf("") }
    var newPasscode by remember { mutableStateOf("") }
    var confirmPasscode by remember { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }

    Dialog(onDismissRequest = { if (!isLoading) onDismiss() }) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = p.card,
            border = BorderStroke(1.dp, p.border),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("admin_change_passcode_dialog")
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Key,
                        contentDescription = "Change Passcode",
                        tint = p.accent,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Change Admin Passcode",
                        color = p.textPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                OutlinedTextField(
                    value = currentPasscode,
                    onValueChange = { currentPasscode = it; localError = null },
                    label = { Text("Current Passcode", fontSize = 12.sp) },
                    singleLine = true,
                    enabled = !isLoading,
                    visualTransformation = PasswordVisualTransformation(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = p.accent,
                        unfocusedBorderColor = p.border,
                        focusedTextColor = p.textPrimary,
                        unfocusedTextColor = p.textPrimary
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_current_passcode_input")
                )

                OutlinedTextField(
                    value = newPasscode,
                    onValueChange = { newPasscode = it; localError = null },
                    label = { Text("New Passcode (min 6 chars)", fontSize = 12.sp) },
                    singleLine = true,
                    enabled = !isLoading,
                    visualTransformation = PasswordVisualTransformation(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = p.accent,
                        unfocusedBorderColor = p.border,
                        focusedTextColor = p.textPrimary,
                        unfocusedTextColor = p.textPrimary
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_new_passcode_input")
                )

                OutlinedTextField(
                    value = confirmPasscode,
                    onValueChange = { confirmPasscode = it; localError = null },
                    label = { Text("Confirm New Passcode", fontSize = 12.sp) },
                    singleLine = true,
                    enabled = !isLoading,
                    visualTransformation = PasswordVisualTransformation(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = p.accent,
                        unfocusedBorderColor = p.border,
                        focusedTextColor = p.textPrimary,
                        unfocusedTextColor = p.textPrimary
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_confirm_passcode_input")
                )

                val displayError = localError ?: errorMessage
                if (!displayError.isNullOrBlank()) {
                    Text(
                        text = displayError,
                        color = p.error,
                        fontSize = 12.sp,
                        modifier = Modifier.testTag("admin_change_passcode_error")
                    )
                }

                if (!successMessage.isNullOrBlank()) {
                    Text(
                        text = successMessage,
                        color = p.success,
                        fontSize = 12.sp,
                        modifier = Modifier.testTag("admin_change_passcode_success")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        onClick = onDismiss,
                        enabled = !isLoading,
                        modifier = Modifier.testTag("admin_change_passcode_cancel")
                    ) {
                        Text("Close", color = p.textSecondary)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = {
                            when {
                                currentPasscode.isBlank() -> localError = "Enter current passcode."
                                newPasscode.trim().length < 6 -> localError = "New passcode must be at least 6 characters."
                                newPasscode != confirmPasscode -> localError = "New passcodes do not match."
                                else -> onSubmit(currentPasscode, newPasscode)
                            }
                        },
                        enabled = !isLoading,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = p.accent,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 44.dp)
                            .testTag("admin_change_passcode_save")
                    ) {
                        if (isLoading) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp)
                            )
                        } else {
                            Text("Update Passcode", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AdminDeviceDetailDialog(
    record: AdminInstallationRecord,
    isLoading: Boolean,
    errorMessage: String?,
    onDismiss: () -> Unit,
    onDeleteDeviceLocation: (String) -> Unit,
    onRequestDeleteDevice: (AdminInstallationRecord) -> Unit = {}
) {
    val p = rememberAdminPalette()
    val channelColor = if (record.releaseChannel.equals("beta", ignoreCase = true)) {
        p.betaColor
    } else {
        p.stableColor
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = p.card,
            border = BorderStroke(1.dp, p.border),
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .heightIn(max = 640.dp)
                .testTag("admin_device_detail_dialog")
        ) {
            Column(
                modifier = Modifier
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PhoneAndroid,
                            contentDescription = "Device Details",
                            tint = p.accent,
                            modifier = Modifier.size(20.dp)
                        )
                        Column {
                            Text(
                                text = "${record.deviceManufacturer} ${record.deviceModel}",
                                color = p.textPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Android ${record.androidVersion}" +
                                    (record.androidSdkInt?.let { " (API $it)" } ?: ""),
                                color = p.textSecondary,
                                fontSize = 11.5.sp
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = channelColor.copy(alpha = 0.16f)
                    ) {
                        Text(
                            text = record.releaseChannel.uppercase(Locale.US),
                            color = channelColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("admin_device_detail_close")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close device details",
                            tint = p.textMuted
                        )
                    }
                }

                if (isLoading) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center
                    ) {
                        CircularProgressIndicator(
                            color = p.accent,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                if (!errorMessage.isNullOrBlank()) {
                    Text(text = errorMessage, color = p.error, fontSize = 12.sp)
                }

                HorizontalDivider(color = p.border)

                DetailKeyValue("Installation ID", record.installationId, p, monospace = true)
                DetailKeyValue("Installation Source", record.installationSource, p)
                if (!record.previousInstallationSource.isNullOrBlank() &&
                    record.previousInstallationSource != record.installationSource
                ) {
                    DetailKeyValue("Previous Source", record.previousInstallationSource, p)
                }
                DetailKeyValue(
                    "App Version",
                    "v${record.appVersion} (Build ${record.appVersionCode})",
                    p
                )
                DetailKeyValue("Release Channel", record.releaseChannel.replaceFirstChar { it.uppercase() }, p)
                DetailKeyValue("Update Status", formatUpdateStatusLabel(record.updateStatus), p)
                if (!record.previousAppVersion.isNullOrBlank()) {
                    val prevCodeSuffix = record.previousAppVersionCode?.let { " (Build $it)" } ?: ""
                    DetailKeyValue("Previous Version", "v${record.previousAppVersion}$prevCodeSuffix", p)
                }
                if (record.updateCount > 0) {
                    DetailKeyValue("Total Updates", record.updateCount.toString(), p)
                }
                DetailKeyValue("Installed", formatAdminTimestamp(record.installedAtIso), p)
                DetailKeyValue("Last Active", formatAdminTimestamp(record.lastActiveAtIso), p)
                if (!record.lastUpdatedAtIso.isNullOrBlank()) {
                    DetailKeyValue("Last Upgraded", formatAdminTimestamp(record.lastUpdatedAtIso), p)
                }

                if (record.updateHistory.isNotEmpty()) {
                    HorizontalDivider(color = p.border)
                    Text(
                        text = "Update History (${record.updateHistory.size})",
                        color = p.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    record.updateHistory.take(8).forEach { entry ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = p.cardElevated,
                            border = BorderStroke(1.dp, p.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "v${entry.previousVersion} → v${entry.newVersion}",
                                        color = p.textPrimary,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = entry.releaseChannel.uppercase(Locale.US),
                                        color = p.accent,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "Source: ${entry.installationSource}",
                                        color = p.textSecondary,
                                        fontSize = 10.5.sp
                                    )
                                    Text(
                                        text = formatAdminTimestamp(entry.updatedAtIso),
                                        color = p.textMuted,
                                        fontSize = 10.5.sp
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = p.border)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = if (record.hasLocation && record.location != null) {
                            Icons.Rounded.LocationOn
                        } else {
                            Icons.Rounded.LocationOff
                        },
                        contentDescription = "Location status",
                        tint = if (record.hasLocation && record.location != null) p.success else p.textMuted,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Permission-Based Location",
                        color = p.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                val loc = record.location
                if (record.hasLocation && loc != null) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = p.cardElevated,
                        border = BorderStroke(1.dp, p.border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_device_detail_location_available")
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            DetailKeyValue(
                                "Coordinates",
                                String.format(Locale.US, "%.6f, %.6f", loc.latitude, loc.longitude),
                                p,
                                monospace = true
                            )
                            DetailKeyValue(
                                "Approximate Location",
                                loc.approximateLocation ?: "Not resolved",
                                p
                            )
                            loc.accuracyMeters?.let {
                                DetailKeyValue("Accuracy", String.format(Locale.US, "±%.1f m", it), p)
                            }
                            DetailKeyValue("Captured At", formatAdminTimestamp(loc.capturedAtIso), p)
                            DetailKeyValue("Retention Policy", "${loc.retentionDays} days", p)

                            OutlinedButton(
                                onClick = { onDeleteDeviceLocation(record.installationId) },
                                border = BorderStroke(1.dp, p.error.copy(alpha = 0.5f)),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 44.dp)
                                    .testTag("admin_delete_device_location_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = "Delete stored device location",
                                    tint = p.error,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Delete Stored Location", color = p.error, fontSize = 12.sp)
                            }
                        }
                    }
                } else {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = p.cardElevated,
                        border = BorderStroke(1.dp, p.border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_device_detail_location_unavailable")
                    ) {
                        Text(
                            text = "Location Unavailable",
                            color = p.textSecondary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                if (record.recentActivity.isNotEmpty()) {
                    HorizontalDivider(color = p.border)
                    Text(
                        text = "Recent Activity",
                        color = p.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    record.recentActivity.take(8).forEach { ev ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${ev.eventType.replace('_', ' ')} • v${ev.appVersion}",
                                color = p.textSecondary,
                                fontSize = 11.5.sp
                            )
                            Text(
                                text = formatAdminTimestamp(ev.occurredAtIso),
                                color = p.textMuted,
                                fontSize = 11.sp
                            )
                        }
                    }
                }

                HorizontalDivider(color = p.border)

                OutlinedButton(
                    onClick = { onRequestDeleteDevice(record) },
                    border = BorderStroke(1.dp, p.error.copy(alpha = 0.65f)),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 46.dp)
                        .testTag("admin_detail_delete_device_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Delete installation device",
                        tint = p.error,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Delete Device Installation",
                        color = p.error,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
fun AdminDeleteDeviceConfirmDialog(
    record: AdminInstallationRecord,
    isDeleting: Boolean,
    onDismiss: () -> Unit,
    onConfirmDelete: (String) -> Unit
) {
    val p = rememberAdminPalette()

    Dialog(onDismissRequest = { if (!isDeleting) onDismiss() }) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = p.card,
            border = BorderStroke(1.dp, p.border),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("admin_delete_device_confirm_dialog")
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Confirm Delete Device",
                        tint = p.error,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Delete Device Installation?",
                        color = p.textPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Text(
                    text = "This will permanently remove this device installation record and update dashboard statistics immediately. The deleted installation ID will not automatically reappear.",
                    color = p.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = p.cardElevated,
                    border = BorderStroke(1.dp, p.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        DetailKeyValue("Device", "${record.deviceManufacturer} ${record.deviceModel}", p)
                        DetailKeyValue("Version", "v${record.appVersion} (${record.releaseChannel.uppercase(Locale.US)})", p)
                        DetailKeyValue("Source", record.installationSource, p)
                        DetailKeyValue("Installation ID", record.installationId, p, monospace = true)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onDismiss,
                        enabled = !isDeleting,
                        modifier = Modifier.testTag("admin_delete_device_cancel_button")
                    ) {
                        Text("Cancel", color = p.textSecondary)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = { onConfirmDelete(record.installationId) },
                        enabled = !isDeleting,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = p.error,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 44.dp)
                            .testTag("admin_delete_device_confirm_button")
                    ) {
                        if (isDeleting) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Deleting...", fontSize = 12.5.sp)
                        } else {
                            Text("Delete Permanently", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AdminBulkDeleteConfirmDialog(
    selectedCount: Int,
    isDeleting: Boolean,
    onDismiss: () -> Unit,
    onConfirmBulkDelete: () -> Unit
) {
    val p = rememberAdminPalette()

    Dialog(onDismissRequest = { if (!isDeleting) onDismiss() }) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = p.card,
            border = BorderStroke(1.dp, p.border),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("admin_bulk_delete_confirm_dialog")
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Confirm Bulk Delete",
                        tint = p.error,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Delete $selectedCount Selected ${if (selectedCount == 1) "Device" else "Devices"}?",
                        color = p.textPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Text(
                    text = "Are you sure you want to permanently delete the $selectedCount selected device installation records? Unselected devices will not be affected, and deleted installation IDs will not reappear via background sync.",
                    color = p.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onDismiss,
                        enabled = !isDeleting,
                        modifier = Modifier.testTag("admin_bulk_delete_cancel_button")
                    ) {
                        Text("Cancel", color = p.textSecondary)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = onConfirmBulkDelete,
                        enabled = !isDeleting,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = p.error,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 44.dp)
                            .testTag("admin_bulk_delete_confirm_button")
                    ) {
                        if (isDeleting) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Deleting...", fontSize = 12.5.sp)
                        } else {
                            Text(
                                text = "Delete $selectedCount ${if (selectedCount == 1) "Device" else "Devices"}",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AdminClearAllStatsConfirmDialog(
    isClearing: Boolean,
    onDismiss: () -> Unit,
    onConfirmClearAll: () -> Unit
) {
    val p = rememberAdminPalette()

    Dialog(onDismissRequest = { if (!isClearing) onDismiss() }) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = p.card,
            border = BorderStroke(1.dp, p.border),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("admin_clear_all_stats_confirm_dialog")
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Clear All Installation Stats",
                        tint = p.error,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "Clear All Installation Stats?",
                        color = p.textPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Text(
                    text = "This will permanently clear all historical installation statistics, device records, and activity counts so installation tracking starts fresh from now only (0 installations). Previous installation IDs will not automatically repopulate.",
                    color = p.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onDismiss,
                        enabled = !isClearing,
                        modifier = Modifier.testTag("admin_clear_all_stats_cancel_button")
                    ) {
                        Text("Cancel", color = p.textSecondary)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = onConfirmClearAll,
                        enabled = !isClearing,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = p.error,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 44.dp)
                            .testTag("admin_clear_all_stats_confirm_button")
                    ) {
                        if (isClearing) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Clearing...", fontSize = 12.5.sp)
                        } else {
                            Text(
                                text = "Clear All & Start From Now",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailKeyValue(
    label: String,
    value: String,
    p: AdminPalette,
    monospace: Boolean = false
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            color = p.textMuted,
            fontSize = 11.5.sp,
            modifier = Modifier.padding(end = 12.dp)
        )
        Text(
            text = value,
            color = p.textPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

internal fun formatUpdateStatusLabel(status: String): String {
    return when (status.lowercase(Locale.US)) {
        "new_install" -> "New Install"
        "up_to_date" -> "Up to Date"
        "update_available" -> "Update Available"
        "updated" -> "Updated"
        else -> status.replace('_', ' ').replaceFirstChar { it.uppercase() }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LocationTrackingPrivacyDialog(
    state: LocationTrackingPrivacyState,
    onDismiss: () -> Unit,
    onSetOptIn: (Boolean) -> Unit,
    onPermissionResult: (Boolean) -> Unit,
    onRetentionDaysChanged: (Int) -> Unit,
    onDeleteStoredLocation: () -> Unit
) {
    val p = rememberAdminPalette()
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        onPermissionResult(granted)
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = p.card,
            border = BorderStroke(1.dp, p.border),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("location_privacy_dialog")
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Installation & Location Privacy",
                        color = p.textPrimary,
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("location_privacy_close")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close",
                            tint = p.textMuted
                        )
                    }
                }

                Text(
                    text = "CTECS records a random installation ID and app version for release health. " +
                        "Optional foreground location sharing is off by default, never runs in the background, " +
                        "and can be declined or deleted at any time.",
                    color = p.textSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(p.cardElevated)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text(
                            text = "Share Foreground Location",
                            color = p.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = if (state.isOptedIn && state.hasOsPermission) {
                                "Enabled (foreground / on-demand only)"
                            } else if (state.isOptedIn) {
                                "Permission required"
                            } else {
                                "Disabled — Location Unavailable"
                            },
                            color = p.textMuted,
                            fontSize = 11.sp
                        )
                    }
                    Switch(
                        checked = state.isOptedIn,
                        onCheckedChange = { wantEnable ->
                            if (wantEnable && !state.hasOsPermission) {
                                onSetOptIn(true)
                                permissionLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.ACCESS_COARSE_LOCATION,
                                        Manifest.permission.ACCESS_FINE_LOCATION
                                    )
                                )
                            } else {
                                onSetOptIn(wantEnable)
                            }
                        },
                        modifier = Modifier.testTag("location_privacy_opt_in_switch")
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Retention Period",
                        color = p.textSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(7, 30, 90).forEach { days ->
                            val selected = state.retentionDays == days
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = if (selected) p.accent.copy(alpha = 0.16f) else p.cardElevated,
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) p.accent else p.border
                                ),
                                modifier = Modifier
                                    .clickable { onRetentionDaysChanged(days) }
                                    .testTag("location_retention_${days}d")
                            ) {
                                Text(
                                    text = "$days days",
                                    color = if (selected) p.accent else p.textSecondary,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }
                }

                if (!state.statusMessage.isNullOrBlank()) {
                    Text(
                        text = state.statusMessage,
                        color = p.textSecondary,
                        fontSize = 11.5.sp
                    )
                }

                OutlinedButton(
                    onClick = onDeleteStoredLocation,
                    enabled = !state.isSyncing,
                    border = BorderStroke(1.dp, p.error.copy(alpha = 0.5f)),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 44.dp)
                        .testTag("location_privacy_delete_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "Delete stored location data",
                        tint = p.error,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Delete Stored Location Data", color = p.error, fontSize = 12.5.sp)
                }
            }
        }
    }
}
