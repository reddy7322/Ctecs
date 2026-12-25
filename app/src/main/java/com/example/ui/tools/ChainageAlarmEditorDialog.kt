package com.example.ui.tools

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.model.Chainage
import com.example.model.ChainageAlarmItem
import com.example.ui.theme.CtecsTheme

/**
 * Compact Add / Edit Chainage Alarm popup.
 * Intentionally contains ONLY: Target Chainage, Background Monitoring ON/OFF, SAVE, and CANCEL.
 * All sound, voice, distance-interval, volume, and vibration preferences live in Global Alarm Settings.
 */
@Composable
internal fun ChainageAlarmEditorDialog(
    existingAlarm: ChainageAlarmItem?,
    currentChainageFallback: String,
    externalError: String? = null,
    onRequestBackgroundPermission: (Boolean, (Boolean) -> Unit) -> Unit,
    onDismiss: () -> Unit,
    onSave: (targetChainageMetres: Long, backgroundMonitoringEnabled: Boolean) -> Unit
) {
    val c = CtecsTheme.colors
    var chainageInput by remember(existingAlarm?.id) {
        mutableStateOf(
            existingAlarm?.formattedTargetChainage
                ?: currentChainageFallback.takeIf { it.isNotBlank() && it != "--+---" }
                ?: ""
        )
    }
    var backgroundMonitoring by remember(existingAlarm?.id) {
        mutableStateOf(existingAlarm?.backgroundMonitoringEnabled ?: true)
    }
    var localError by remember(existingAlarm?.id) { mutableStateOf<String?>(null) }

    val displayedError = localError ?: externalError

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .testTag("chainage_alarm_add_dialog"),
            shape = RoundedCornerShape(16.dp),
            color = c.surface,
            border = BorderStroke(1.dp, c.subtleSeparator),
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp)
            ) {
                Text(
                    text = if (existingAlarm == null) "ADD CHAINAGE ALARM" else "EDIT CHAINAGE ALARM",
                    color = c.textPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp
                )

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = "Target Chainage",
                    color = c.textSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedTextField(
                    value = chainageInput,
                    onValueChange = { raw ->
                        chainageInput = raw.filter { it.isDigit() || it == '+' || it == '.' }
                        if (localError != null) localError = null
                    },
                    placeholder = {
                        Text(
                            text = "168+400",
                            color = c.textSecondary.copy(alpha = 0.6f),
                            fontFamily = FontFamily.Monospace
                        )
                    },
                    singleLine = true,
                    isError = displayedError != null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    textStyle = androidx.compose.ui.text.TextStyle(
                        color = c.textPrimary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = c.accent,
                        unfocusedBorderColor = c.subtleSeparator,
                        focusedContainerColor = c.background,
                        unfocusedContainerColor = c.background,
                        cursorColor = c.accent
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("chainage_alarm_target_input")
                )

                if (displayedError != null) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = displayedError,
                        color = c.error,
                        fontSize = 12.sp,
                        modifier = Modifier.testTag("chainage_alarm_input_error")
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))
                HorizontalDivider(color = c.subtleSeparator)
                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Background Monitoring",
                        color = c.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Switch(
                        checked = backgroundMonitoring,
                        onCheckedChange = { desired ->
                            if (desired) {
                                onRequestBackgroundPermission(true) { granted ->
                                    backgroundMonitoring = granted
                                }
                            } else {
                                backgroundMonitoring = false
                            }
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = c.accent
                        ),
                        modifier = Modifier.testTag("chainage_alarm_bg_switch")
                    )
                }

                Spacer(modifier = Modifier.height(18.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("chainage_alarm_cancel_button")
                    ) {
                        Text(
                            text = "CANCEL",
                            color = c.textSecondary,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.5.sp
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = {
                            val parsed = parseForgivingChainage(chainageInput)?.metres
                            if (parsed == null) {
                                localError = "Enter a valid chainage (e.g. 168+400)"
                            } else {
                                onSave(parsed, backgroundMonitoring)
                            }
                        },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = c.accent,
                            contentColor = Color.White
                        ),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("chainage_alarm_save_button")
                    ) {
                        Text(
                            text = "SAVE",
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.5.sp
                        )
                    }
                }
            }
        }
    }
}

internal fun parseForgivingChainage(raw: String): Chainage? {
    val trimmed = raw.trim()
    if (trimmed.isBlank()) return null
    val cleaned = trimmed
        .replace(Regex("^CH\\s*", RegexOption.IGNORE_CASE), "")
        .replace(",", "")
        .trim()
    if (cleaned.isBlank() || cleaned.startsWith("-")) return null
    if (cleaned.equals("NaN", ignoreCase = true) || cleaned.contains("Infinity", ignoreCase = true)) {
        return null
    }
    if (cleaned.contains("+")) {
        val parsed = runCatching { Chainage.parse(cleaned) }.getOrNull() ?: return null
        return parsed.takeIf { it.metres in 0L..ChainageAlarmItem.MAX_CHAINAGE_METRES }
    }
    if (cleaned.endsWith("m", ignoreCase = true)) {
        val numText = cleaned.dropLast(1).trim()
        val m = numText.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 } ?: return null
        if (m > ChainageAlarmItem.MAX_CHAINAGE_METRES.toDouble()) return null
        return Chainage(m.toLong())
    }
    val kmValue = cleaned.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 } ?: return null
    val metres = kmValue * 1000.0
    if (!metres.isFinite() || metres < 0.0 || metres > ChainageAlarmItem.MAX_CHAINAGE_METRES.toDouble()) {
        return null
    }
    return Chainage(kotlin.math.round(metres).toLong())
}
