package com.example.ui.tools

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.model.Chainage
import com.example.model.ChainageAlarmDirectionFilter
import com.example.model.ChainageAlarmItem
import com.example.model.ChainageAlarmSideFilter
import com.example.ui.theme.CtecsTheme
import java.util.UUID

/**
 * Compact dark glass-inspired dialog for creating or editing a Chainage Alarm.
 * Pre-selects the global default announcement distance when creating a new alarm.
 */
@Composable
internal fun ChainageAlarmEditorDialog(
    initialAlarm: ChainageAlarmItem?,
    suggestedChainageMetres: Long,
    defaultAnnouncementDistanceMetres: Int,
    onDismiss: () -> Unit,
    onSave: (ChainageAlarmItem) -> Unit
) {
    val c = CtecsTheme.colors
    var chainageInput by remember(initialAlarm) {
        mutableStateOf(
            initialAlarm?.formattedTargetChainage
                ?: Chainage(suggestedChainageMetres.coerceAtLeast(0L)).format()
        )
    }
    var labelInput by remember(initialAlarm) { mutableStateOf(initialAlarm?.label.orEmpty()) }
    var sideFilter by remember(initialAlarm) {
        mutableStateOf(initialAlarm?.sideFilter ?: ChainageAlarmSideFilter.ANY)
    }
    var directionFilter by remember(initialAlarm) {
        mutableStateOf(initialAlarm?.directionFilter ?: ChainageAlarmDirectionFilter.ANY)
    }
    var selectedStages by remember(initialAlarm, defaultAnnouncementDistanceMetres) {
        mutableStateOf(
            initialAlarm?.normalizedStagesDescending?.toSet()
                ?: setOf(defaultAnnouncementDistanceMetres.coerceIn(50, 10_000), 100, 0)
        )
    }
    var customStageInput by remember { mutableStateOf("") }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.62f))
                .clickable(onClick = onDismiss)
                .padding(horizontal = 20.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = Color(0xFF111620),
                border = BorderStroke(1.dp, Color(0x28FFFFFF)),
                modifier = Modifier
                    .widthIn(max = 500.dp)
                    .fillMaxWidth()
                    .heightIn(max = 700.dp)
                    .clickable(enabled = false) {}
                    .testTag("chainage_alarm_dialog")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(11.dp)
                ) {
                    Text(
                        text = if (initialAlarm == null) "New Chainage Alarm" else "Edit Alarm",
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 16.5.sp
                    )

                    OutlinedTextField(
                        value = chainageInput,
                        onValueChange = {
                            chainageInput = it
                            errorMessage = null
                        },
                        label = { Text("Target Chainage (e.g. 145+000)", fontSize = 12.sp) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Ascii,
                            imeAction = ImeAction.Next
                        ),
                        isError = errorMessage != null,
                        supportingText = errorMessage?.let { msg ->
                            { Text(msg, color = c.error, fontSize = 11.sp) }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("chainage_alarm_target_input")
                    )

                    OutlinedTextField(
                        value = labelInput,
                        onValueChange = { labelInput = it },
                        label = { Text("Label (Optional)", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("chainage_alarm_label_input")
                    )

                    Text("Side", color = Color(0xFF94A3B8), fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ChainageAlarmSideFilter.entries.forEach { option ->
                            val active = sideFilter == option
                            EditorSegmentChip(
                                label = option.label,
                                active = active,
                                accent = c.accent,
                                onClick = { sideFilter = option },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("chainage_alarm_side_${option.storageKey}")
                            )
                        }
                    }

                    Text("Direction", color = Color(0xFF94A3B8), fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ChainageAlarmDirectionFilter.entries.forEach { option ->
                            val active = directionFilter == option
                            EditorSegmentChip(
                                label = option.label,
                                active = active,
                                accent = c.accent,
                                onClick = { directionFilter = option },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("chainage_alarm_dir_${option.storageKey}")
                            )
                        }
                    }

                    Text("Announcement Distance", color = Color(0xFF94A3B8), fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                    val allStagesToShow = remember(selectedStages) {
                        (ChainageAlarmItem.PRESET_STAGE_DISTANCES_METRES + selectedStages)
                            .distinct()
                            .sortedDescending()
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        allStagesToShow.chunked(3).forEach { stageRow ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                stageRow.forEach { stageM ->
                                    val active = stageM in selectedStages
                                    EditorSegmentChip(
                                        label = ChainageAlarmItem.formatStageLabel(stageM),
                                        active = active,
                                        accent = c.accent,
                                        onClick = {
                                            val next = if (active) selectedStages - stageM else selectedStages + stageM
                                            if (next.isNotEmpty()) selectedStages = next
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("chainage_alarm_stage_$stageM")
                                    )
                                }
                                repeat(3 - stageRow.size) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedTextField(
                            value = customStageInput,
                            onValueChange = { ch -> customStageInput = ch.filter { it.isDigit() }.take(5) },
                            label = { Text("Custom (m)", fontSize = 12.sp) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("chainage_alarm_custom_stage_input")
                        )
                        OutlinedButton(
                            onClick = {
                                val parsed = customStageInput.toIntOrNull()
                                if (parsed != null && parsed in 0..10_000) {
                                    selectedStages = selectedStages + parsed
                                    customStageInput = ""
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, Color(0x30FFFFFF)),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("chainage_alarm_add_custom_stage_button")
                        ) {
                            Text("Add", color = Color.White, fontSize = 12.5.sp)
                        }
                    }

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
                            Text("Cancel", color = Color(0xFF94A3B8))
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = {
                                val parsedChainage = parseForgivingChainage(chainageInput)
                                if (parsedChainage == null) {
                                    errorMessage = "Enter a valid chainage such as 145+000"
                                    return@Button
                                }
                                val item = ChainageAlarmItem(
                                    id = initialAlarm?.id ?: UUID.randomUUID().toString(),
                                    label = labelInput.trim(),
                                    targetChainageMetres = parsedChainage.metres,
                                    sideFilter = sideFilter,
                                    directionFilter = directionFilter,
                                    stageDistancesMetres = selectedStages.toList().sortedDescending(),
                                    enabled = initialAlarm?.enabled ?: true,
                                    createdAtMs = initialAlarm?.createdAtMs ?: System.currentTimeMillis()
                                )
                                onSave(item)
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = c.accent,
                                contentColor = Color.White
                            ),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("chainage_alarm_save_button")
                        ) {
                            Text("Save Alarm", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EditorSegmentChip(
    label: String,
    active: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (active) accent.copy(alpha = 0.2f) else Color(0xFF181F2C),
        border = BorderStroke(
            1.dp,
            if (active) accent else Color(0x1CFFFFFF)
        ),
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp)) {
            Text(
                text = label,
                color = if (active) Color.White else Color(0xFFCBD5E1),
                fontSize = 11.5.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1
            )
        }
    }
}

internal fun parseForgivingChainage(rawInput: String): Chainage? {
    return try {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null
        val maxMetres = com.example.model.ChainageAlarmItem.MAX_CHAINAGE_METRES
        val normalized = trimmed.replace(",", "").replace("CH", "", ignoreCase = true).trim()
        if (normalized.isEmpty() || normalized.startsWith("-")) return null
        Chainage.parse(trimmed)?.takeIf { it.metres in 0L..maxMetres }?.let { return it }
        if (normalized.all { it.isDigit() }) {
            val metres = normalized.toLongOrNull() ?: return null
            return if (metres in 0L..maxMetres) Chainage(metres) else null
        }
        normalized.toDoubleOrNull()?.let { kmDecimal ->
            if (kmDecimal.isFinite() && kmDecimal >= 0.0) {
                val metresDouble = kmDecimal * 1000.0
                if (metresDouble.isFinite() && metresDouble <= maxMetres.toDouble()) {
                    return Chainage(kotlin.math.round(metresDouble).toLong())
                }
            }
        }
        null
    } catch (_: Exception) {
        null
    }
}
