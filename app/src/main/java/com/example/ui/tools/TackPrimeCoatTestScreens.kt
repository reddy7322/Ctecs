package com.example.ui.tools

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.MainViewModel
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.isAppDarkTheme
import kotlinx.coroutines.delay

@Composable
fun TackCoatTestScreen(viewModel: MainViewModel, context: Context) {
    CoatFieldTestWorkspace(
        testType = CoatTestType.TACK_COAT,
        viewModel = viewModel,
        context = context
    )
}

@Composable
fun PrimeCoatTestScreen(viewModel: MainViewModel, context: Context) {
    CoatFieldTestWorkspace(
        testType = CoatTestType.PRIME_COAT,
        viewModel = viewModel,
        context = context
    )
}

private data class CoatPalette(
    val canvas: Color,
    val fieldBg: Color,
    val subtleBg: Color,
    val border: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val accent: Color,
    val pass: Color,
    val fail: Color,
    val review: Color
)

@Composable
private fun rememberCoatPalette(): CoatPalette {
    val isDark = isAppDarkTheme()
    val c = CtecsTheme.colors
    return remember(isDark, c) {
        if (isDark) {
            CoatPalette(
                canvas = Color(0xFF000000),
                fieldBg = Color(0xFF0D1016),
                subtleBg = Color(0xFF080A0F),
                border = Color(0xFF232836),
                textPrimary = Color(0xFFF8FAFC),
                textSecondary = Color(0xFF94A3B8),
                accent = c.accent,
                pass = Color(0xFF22C55E),
                fail = Color(0xFFEF4444),
                review = Color(0xFFF59E0B)
            )
        } else {
            CoatPalette(
                canvas = Color(0xFFFFFFFF),
                fieldBg = Color(0xFFF8FAFC),
                subtleBg = Color(0xFFF1F5F9),
                border = Color(0xFFCBD5E1),
                textPrimary = Color(0xFF0F172A),
                textSecondary = Color(0xFF475569),
                accent = c.accent,
                pass = Color(0xFF15803D),
                fail = Color(0xFFB91C1C),
                review = Color(0xFFB45309)
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CoatFieldTestWorkspace(
    testType: CoatTestType,
    viewModel: MainViewModel,
    context: Context
) {
    val repository = remember(context) { CoatTestLocalRepository.getInstance(context) }
    val allRecords by repository.records.collectAsStateWithLifecycle()
    val savedRecords = remember(allRecords, testType) {
        allRecords.filter { it.testType == testType }
    }
    val liveMatch by viewModel.liveMatchResult.collectAsStateWithLifecycle()
    val projectProfile by viewModel.projectProfile.collectAsStateWithLifecycle()
    val palette = rememberCoatPalette()

    var record by remember(testType) {
        mutableStateOf(
            CoatTestRecord(
                testType = testType,
                chainage = liveMatch.chainage?.format()?.takeIf { it.isNotBlank() } ?: "",
                side = projectProfile.roadSide.label.takeIf { it in CoatTestSpecifications.sidePresets } ?: "RHS",
                lane = projectProfile.lane.takeIf { it.isNotBlank() && !it.equals("None", ignoreCase = true) } ?: "L1"
            )
        )
    }
    var showSavedList by remember { mutableStateOf(false) }
    var autoSavedIndicator by remember { mutableStateOf("Auto-save ready") }
    var recordPendingDelete by remember { mutableStateOf<CoatTestRecord?>(null) }
    var specMenuExpanded by remember { mutableStateOf(false) }

    val evaluation = remember(record) { CoatTestEvaluator.evaluate(record) }
    val selectedSpec = remember(record.specId, testType) {
        CoatTestSpecifications.findSpec(testType, record.specId)
    }

    // Automatic offline persistence with light debounce whenever meaningful data exists
    LaunchedEffect(record) {
        if (!record.hasMeaningfulUserData()) {
            autoSavedIndicator = "Draft"
            return@LaunchedEffect
        }
        autoSavedIndicator = "Saving..."
        delay(350)
        repository.upsert(record)
        autoSavedIndicator = "Saved offline"
    }

    val exportPdf: (CoatTestRecord) -> Unit = { target ->
        val eval = CoatTestEvaluator.evaluate(target)
        if (target.hasMeaningfulUserData()) {
            repository.upsert(target)
        }
        CoatTestPdfGenerator.generatePdf(context, target, eval, projectProfile)
            .onSuccess { pdfFile ->
                CoatTestPdfGenerator.sharePdf(context, pdfFile, testType)
                    .onFailure { err ->
                        Toast.makeText(context, "PDF saved: ${pdfFile.name} (${err.message})", Toast.LENGTH_SHORT).show()
                    }
            }
            .onFailure { err ->
                Toast.makeText(context, "PDF failed: ${err.message}", Toast.LENGTH_SHORT).show()
            }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.canvas)
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Compact Utility Bar (Auto-save indicator + New + Saved Records + PDF)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, palette.border, RoundedCornerShape(6.dp))
                .background(palette.subtleBg, RoundedCornerShape(6.dp))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = autoSavedIndicator,
                fontSize = 11.sp,
                color = palette.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .testTag("coat_autosave_status")
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CompactActionButton(
                    label = "New",
                    icon = Icons.Default.Add,
                    palette = palette,
                    testTag = "coat_new_test_button",
                    onClick = {
                        record = CoatTestRecord(
                            testType = testType,
                            chainage = liveMatch.chainage?.format()?.takeIf { it.isNotBlank() } ?: "",
                            side = record.side,
                            lane = record.lane,
                            materialType = record.materialType,
                            customMaterialType = record.customMaterialType,
                            specId = record.specId,
                            approvedMinRateText = record.approvedMinRateText,
                            approvedMaxRateText = record.approvedMaxRateText
                        )
                        showSavedList = false
                    }
                )
                CompactActionButton(
                    label = "Saved (${savedRecords.size})",
                    icon = Icons.Default.FolderOpen,
                    palette = palette,
                    highlighted = showSavedList,
                    testTag = "coat_saved_toggle_button",
                    onClick = { showSavedList = !showSavedList }
                )
                CompactActionButton(
                    label = "PDF",
                    icon = Icons.Default.PictureAsPdf,
                    palette = palette,
                    accentFill = true,
                    testTag = "coat_export_pdf_button",
                    onClick = { exportPdf(record) }
                )
            }
        }

        // Collapsible Saved Records List (Edit or Export PDF)
        if (showSavedList) {
            SavedCoatRecordsSection(
                records = savedRecords,
                activeRecordId = record.id,
                palette = palette,
                onEdit = { selected ->
                    record = selected
                    showSavedList = false
                },
                onExportPdf = exportPdf,
                onRequestDelete = { recordPendingDelete = it }
            )
        }

        // Section 1: Test Details
        SectionHeader(title = "TEST DETAILS", subtitle = testType.morthClauseReference, palette = palette)

        // Row: Chainage (with 1-tap GPS sync) + Date
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            CompactTextField(
                label = "Chainage",
                value = record.chainage,
                onValueChange = { record = record.copy(chainage = it) },
                placeholder = "e.g. 12+450",
                palette = palette,
                modifier = Modifier.weight(1.25f),
                testTag = "coat_chainage_input",
                trailing = {
                    IconButton(
                        onClick = {
                            val gpsCh = liveMatch.chainage?.format()
                            if (!gpsCh.isNullOrBlank()) {
                                record = record.copy(chainage = gpsCh)
                            } else {
                                Toast.makeText(context, "No active GPS chainage match", Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("coat_gps_chainage_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.MyLocation,
                            contentDescription = "Use current GPS chainage",
                            tint = palette.accent,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            )
            CompactTextField(
                label = "Date",
                value = record.dateString,
                onValueChange = { record = record.copy(dateString = it) },
                placeholder = "dd-MM-yyyy",
                palette = palette,
                modifier = Modifier.weight(0.95f),
                testTag = "coat_date_input"
            )
        }

        // Row: Side + Lane + Temperature
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            Column(modifier = Modifier.weight(1.1f)) {
                FieldLabel("Side", palette)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    CoatTestSpecifications.sidePresets.forEach { sideOption ->
                        val selected = record.side.equals(sideOption, ignoreCase = true)
                        CompactChip(
                            label = sideOption,
                            selected = selected,
                            palette = palette,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("coat_side_$sideOption"),
                            onClick = { record = record.copy(side = sideOption) }
                        )
                    }
                }
            }
            CompactTextField(
                label = "Lane",
                value = record.lane,
                onValueChange = { record = record.copy(lane = it) },
                placeholder = "L1 / O/L",
                palette = palette,
                modifier = Modifier.weight(0.75f),
                testTag = "coat_lane_input"
            )
            CompactTextField(
                label = "Temp (°C)",
                value = record.temperatureC,
                onValueChange = { record = record.copy(temperatureC = sanitizeDecimalInput(it, allowMinus = true)) },
                placeholder = "e.g. 32",
                keyboardType = KeyboardType.Decimal,
                palette = palette,
                modifier = Modifier.weight(0.7f),
                testTag = "coat_temp_input"
            )
        }

        // Material Type (Binder Type / Primer Type)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FieldLabel(testType.materialLabel, palette)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CoatTestSpecifications.materialPresetsFor(testType).forEach { mat ->
                    CompactChip(
                        label = mat,
                        selected = record.materialType == mat,
                        palette = palette,
                        modifier = Modifier.testTag("coat_material_${mat.replace(" ", "_")}"),
                        onClick = { record = record.copy(materialType = mat) }
                    )
                }
            }
            if (record.materialType == "Other approved") {
                CompactTextField(
                    label = "Specify Approved ${testType.materialLabel}",
                    value = record.customMaterialType,
                    onValueChange = { record = record.copy(customMaterialType = it) },
                    placeholder = "Enter approved grade",
                    palette = palette,
                    modifier = Modifier.fillMaxWidth(),
                    testTag = "coat_custom_material_input"
                )
            }
        }

        // Applicable Specification Selector (MoRTH / Approved Project Rate)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FieldLabel("Applicable Specification", palette)
            Box(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .border(1.dp, palette.border, RoundedCornerShape(6.dp))
                        .background(palette.fieldBg, RoundedCornerShape(6.dp))
                        .clickable { specMenuExpanded = true }
                        .padding(horizontal = 10.dp, vertical = 10.dp)
                        .testTag("coat_spec_selector"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = selectedSpec.label,
                        fontSize = 13.sp,
                        color = palette.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "Change",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.accent,
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
                DropdownMenu(
                    expanded = specMenuExpanded,
                    onDismissRequest = { specMenuExpanded = false }
                ) {
                    CoatTestSpecifications.specsFor(testType).forEach { option ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = option.label,
                                    fontSize = 13.sp
                                )
                            },
                            onClick = {
                                specMenuExpanded = false
                                record = if (option.isApprovedProjectCustom) {
                                    record.copy(specId = option.id)
                                } else {
                                    record.copy(
                                        specId = option.id,
                                        approvedMinRateText = "",
                                        approvedMaxRateText = ""
                                    )
                                }
                            }
                        )
                    }
                }
            }

            if (selectedSpec.isApprovedProjectCustom ||
                record.approvedMinRateText.isNotBlank() ||
                record.approvedMaxRateText.isNotBlank()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CompactTextField(
                        label = "Approved Min (kg/m²)",
                        value = record.approvedMinRateText,
                        onValueChange = { record = record.copy(approvedMinRateText = sanitizeDecimalInput(it)) },
                        placeholder = if (testType == CoatTestType.TACK_COAT) "e.g. 0.20" else "e.g. 0.70",
                        keyboardType = KeyboardType.Decimal,
                        palette = palette,
                        modifier = Modifier.weight(1f),
                        testTag = "coat_approved_min_input"
                    )
                    CompactTextField(
                        label = "Approved Max (kg/m²)",
                        value = record.approvedMaxRateText,
                        onValueChange = { record = record.copy(approvedMaxRateText = sanitizeDecimalInput(it)) },
                        placeholder = if (testType == CoatTestType.TACK_COAT) "e.g. 0.25" else "e.g. 1.00",
                        keyboardType = KeyboardType.Decimal,
                        palette = palette,
                        modifier = Modifier.weight(1f),
                        testTag = "coat_approved_max_input"
                    )
                }
            }
        }

        HorizontalDivider(color = palette.border, thickness = 1.dp)

        // Section 2: Tray Readings (Min. 3)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            SectionHeader(
                title = "TRAY READINGS",
                subtitle = "Min. ${CoatTestRecord.MIN_REQUIRED_TRAYS} trays (${evaluation.validTrayCount} valid)",
                palette = palette
            )
            CompactActionButton(
                label = "Add Tray",
                icon = Icons.Default.Add,
                palette = palette,
                testTag = "coat_add_tray_button",
                onClick = {
                    val nextNum = (record.trays.size + 1).toString()
                    val lastArea = record.trays.lastOrNull()?.trayAreaSqmText ?: ""
                    record = record.copy(
                        trays = record.trays + CoatTrayReading(
                            trayNumber = nextNum,
                            trayAreaSqmText = lastArea
                        )
                    )
                }
            )
        }

        evaluation.trayResults.forEachIndexed { index, evaluated ->
            TrayReadingRow(
                index = index,
                evaluated = evaluated,
                testType = testType,
                canDelete = record.trays.size > CoatTestRecord.MIN_REQUIRED_TRAYS,
                palette = palette,
                onUpdate = { updatedTray ->
                    val mutable = record.trays.toMutableList()
                    mutable[index] = updatedTray
                    record = record.copy(trays = mutable)
                },
                onDelete = {
                    if (record.trays.size > CoatTestRecord.MIN_REQUIRED_TRAYS) {
                        val remaining = record.trays.toMutableList().apply { removeAt(index) }
                        record = record.copy(trays = remaining)
                    }
                }
            )
        }

        HorizontalDivider(color = palette.border, thickness = 1.dp)

        // Section 3: Automatic Result (Strictly: Average Rate, Applicable Spec Range, Status, Remarks)
        AutomaticResultSection(
            testType = testType,
            evaluation = evaluation,
            userRemarks = record.userRemarks,
            onUserRemarksChange = { record = record.copy(userRemarks = it) },
            palette = palette
        )

        Spacer(modifier = Modifier.height(84.dp))
    }

    // Delete Saved Record Confirmation
    recordPendingDelete?.let { toDelete ->
        AlertDialog(
            onDismissRequest = { recordPendingDelete = null },
            title = { Text("Delete Saved Test?") },
            text = {
                Text("Remove saved ${testType.title} record for ${toDelete.chainage.ifBlank { "unassigned chainage" }} (${toDelete.dateString})?")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        repository.delete(toDelete.id)
                        if (record.id == toDelete.id) {
                            record = CoatTestRecord(testType = testType)
                        }
                        recordPendingDelete = null
                    }
                ) {
                    Text("Delete", color = palette.fail, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { recordPendingDelete = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun TrayReadingRow(
    index: Int,
    evaluated: EvaluatedTrayReading,
    testType: CoatTestType,
    canDelete: Boolean,
    palette: CoatPalette,
    onUpdate: (CoatTrayReading) -> Unit,
    onDelete: () -> Unit
) {
    val tray = evaluated.tray
    val borderColor = if (evaluated.validationError != null) palette.fail else palette.border

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, borderColor, RoundedCornerShape(6.dp))
            .background(palette.subtleBg, RoundedCornerShape(6.dp))
            .padding(8.dp)
            .testTag("coat_tray_row_$index"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "Tray #",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textSecondary
                )
                BasicTextField(
                    value = tray.trayNumber,
                    onValueChange = { onUpdate(tray.copy(trayNumber = it.take(8))) },
                    singleLine = true,
                    textStyle = TextStyle(
                        color = palette.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    ),
                    cursorBrush = SolidColor(palette.accent),
                    modifier = Modifier
                        .width(56.dp)
                        .border(1.dp, palette.border, RoundedCornerShape(4.dp))
                        .background(palette.fieldBg, RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                        .testTag("coat_tray_number_$index")
                )
            }

            if (canDelete) {
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("coat_tray_delete_$index")
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "Remove Tray ${tray.trayNumber}",
                        tint = palette.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            CompactTextField(
                label = "Area (m²)",
                value = tray.trayAreaSqmText,
                onValueChange = { onUpdate(tray.copy(trayAreaSqmText = sanitizeDecimalInput(it))) },
                placeholder = "0.09",
                keyboardType = KeyboardType.Decimal,
                palette = palette,
                modifier = Modifier.weight(1f),
                testTag = "coat_tray_area_$index"
            )
            CompactTextField(
                label = testType.beforeWeightLabel,
                value = tray.weightBeforeKgText,
                onValueChange = { onUpdate(tray.copy(weightBeforeKgText = sanitizeDecimalInput(it))) },
                placeholder = "0.000",
                keyboardType = KeyboardType.Decimal,
                palette = palette,
                modifier = Modifier.weight(1f),
                testTag = "coat_tray_before_$index"
            )
            CompactTextField(
                label = testType.afterWeightLabel,
                value = tray.weightAfterKgText,
                onValueChange = { onUpdate(tray.copy(weightAfterKgText = sanitizeDecimalInput(it))) },
                placeholder = "0.000",
                keyboardType = KeyboardType.Decimal,
                palette = palette,
                modifier = Modifier.weight(1f),
                testTag = "coat_tray_after_$index"
            )
        }

        // Automatic per-tray computed strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.fieldBg, RoundedCornerShape(4.dp))
                .padding(horizontal = 8.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            val matText = evaluated.materialWeightKg?.let { "${CoatTestEvaluator.formatWeight3(it)} kg" } ?: "—"
            val rateText = evaluated.rateKgPerSqm?.let { "${CoatTestEvaluator.formatRate3(it)} kg/m²" } ?: "—"
            Text(
                text = "Material Wt: $matText",
                fontSize = 11.5.sp,
                fontFamily = FontFamily.Monospace,
                color = palette.textSecondary,
                modifier = Modifier.testTag("coat_tray_matwt_$index")
            )
            Text(
                text = "${if (testType == CoatTestType.TACK_COAT) "Spray Rate" else "App. Rate"}: $rateText",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                color = if (evaluated.validationError != null) palette.fail else palette.textPrimary,
                modifier = Modifier.testTag("coat_tray_rate_$index")
            )
        }

        evaluated.validationError?.let { errMsg ->
            Text(
                text = errMsg,
                fontSize = 11.sp,
                color = palette.fail,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun AutomaticResultSection(
    testType: CoatTestType,
    evaluation: CoatTestEvaluation,
    userRemarks: String,
    onUserRemarksChange: (String) -> Unit,
    palette: CoatPalette
) {
    val statusColor = when (evaluation.status) {
        CoatTestStatus.PASS -> palette.pass
        CoatTestStatus.FAIL -> palette.fail
        CoatTestStatus.REVIEW -> palette.review
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, statusColor.copy(alpha = 0.7f), RoundedCornerShape(6.dp))
            .background(palette.subtleBg, RoundedCornerShape(6.dp))
            .padding(10.dp)
            .testTag("coat_result_section"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Row 1: Average Application/Spray Rate + PASS / FAIL / REVIEW Status
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = testType.averageRateLabel,
                    fontSize = 11.sp,
                    color = palette.textSecondary
                )
                Text(
                    text = evaluation.averageRateKgPerSqm?.let {
                        "${CoatTestEvaluator.formatRate3(it)} kg/m²"
                    } ?: "—",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    color = palette.textPrimary,
                    modifier = Modifier.testTag("coat_result_average_rate")
                )
            }

            Surface(
                shape = RoundedCornerShape(6.dp),
                color = statusColor.copy(alpha = 0.16f),
                border = BorderStroke(1.dp, statusColor),
                modifier = Modifier.testTag("coat_result_status")
            ) {
                Text(
                    text = evaluation.status.label,
                    color = statusColor,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }

        // Row 2: Applicable Specification Range
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Specification",
                fontSize = 11.5.sp,
                color = palette.textSecondary
            )
            Text(
                text = evaluation.applicableSpecRangeText,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.textPrimary,
                modifier = Modifier.testTag("coat_result_spec_range")
            )
        }

        // Row 3: Remarks (automatic compliance remark + optional site remark input)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = "Remarks",
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = palette.textSecondary
            )
            Text(
                text = evaluation.autoRemark,
                fontSize = 12.sp,
                color = palette.textPrimary,
                modifier = Modifier.testTag("coat_result_auto_remark")
            )
            CompactTextField(
                label = "Site Remarks (optional)",
                value = userRemarks,
                onValueChange = onUserRemarksChange,
                placeholder = "Add remark for register / PDF...",
                palette = palette,
                modifier = Modifier.fillMaxWidth(),
                testTag = "coat_user_remarks_input"
            )
        }
    }
}

@Composable
private fun SavedCoatRecordsSection(
    records: List<CoatTestRecord>,
    activeRecordId: String,
    palette: CoatPalette,
    onEdit: (CoatTestRecord) -> Unit,
    onExportPdf: (CoatTestRecord) -> Unit,
    onRequestDelete: (CoatTestRecord) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, palette.border, RoundedCornerShape(6.dp))
            .background(palette.subtleBg, RoundedCornerShape(6.dp))
            .padding(8.dp)
            .testTag("coat_saved_records_list"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "SAVED TEST RECORDS (${records.size})",
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = palette.textSecondary
        )
        if (records.isEmpty()) {
            Text(
                text = "No saved tests yet. Readings save automatically as you enter them.",
                fontSize = 12.sp,
                color = palette.textSecondary
            )
        } else {
            records.forEach { item ->
                val eval = remember(item) { CoatTestEvaluator.evaluate(item) }
                val isCurrent = item.id == activeRecordId
                val badgeColor = when (eval.status) {
                    CoatTestStatus.PASS -> palette.pass
                    CoatTestStatus.FAIL -> palette.fail
                    CoatTestStatus.REVIEW -> palette.review
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .border(
                            1.dp,
                            if (isCurrent) palette.accent else palette.border,
                            RoundedCornerShape(6.dp)
                        )
                        .background(palette.fieldBg, RoundedCornerShape(6.dp))
                        .clickable { onEdit(item) }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${item.chainage.ifBlank { "No Chainage" }} • ${item.side} ${item.lane}",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val avgStr = eval.averageRateKgPerSqm?.let { "${CoatTestEvaluator.formatRate3(it)} kg/m²" } ?: "—"
                        Text(
                            text = "${item.dateString} • ${item.effectiveMaterialType} • Avg: $avgStr",
                            fontSize = 11.sp,
                            color = palette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = eval.status.label,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = badgeColor,
                            modifier = Modifier.padding(end = 4.dp)
                        )
                        IconButton(
                            onClick = { onEdit(item) },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Edit,
                                contentDescription = "Edit saved test",
                                tint = palette.accent,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(
                            onClick = { onExportPdf(item) },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.PictureAsPdf,
                                contentDescription = "Export saved test PDF",
                                tint = palette.textPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(
                            onClick = { onRequestDelete(item) },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = "Delete saved test",
                                tint = palette.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String, subtitle: String, palette: CoatPalette) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = title,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.6.sp,
            color = palette.textPrimary
        )
        Text(
            text = subtitle,
            fontSize = 11.sp,
            color = palette.textSecondary
        )
    }
}

@Composable
private fun FieldLabel(text: String, palette: CoatPalette) {
    Text(
        text = text,
        fontSize = 11.sp,
        fontWeight = FontWeight.Medium,
        color = palette.textSecondary,
        modifier = Modifier.padding(bottom = 3.dp)
    )
}

@Composable
private fun CompactTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    palette: CoatPalette,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Text,
    testTag: String = "",
    trailing: (@Composable () -> Unit)? = null
) {
    Column(modifier = modifier) {
        FieldLabel(label, palette)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .border(1.dp, palette.border, RoundedCornerShape(6.dp))
                .background(palette.fieldBg, RoundedCornerShape(6.dp))
                .padding(start = 8.dp, end = if (trailing != null) 2.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        fontSize = 13.sp,
                        color = palette.textSecondary.copy(alpha = 0.55f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
                    textStyle = TextStyle(
                        color = palette.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        fontFamily = if (keyboardType == KeyboardType.Decimal) FontFamily.Monospace else FontFamily.Default
                    ),
                    cursorBrush = SolidColor(palette.accent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (testTag.isNotEmpty()) Modifier.testTag(testTag) else Modifier)
                )
            }
            trailing?.invoke()
        }
    }
}

@Composable
private fun CompactChip(
    label: String,
    selected: Boolean,
    palette: CoatPalette,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val bg = if (selected) palette.accent.copy(alpha = 0.18f) else palette.fieldBg
    val border = if (selected) palette.accent else palette.border
    val textColor = if (selected) palette.accent else palette.textPrimary
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(6.dp))
            .border(1.dp, border, RoundedCornerShape(6.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = textColor,
            maxLines = 1
        )
    }
}

@Composable
private fun CompactActionButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    palette: CoatPalette,
    highlighted: Boolean = false,
    accentFill: Boolean = false,
    testTag: String = "",
    onClick: () -> Unit
) {
    val bg = when {
        accentFill -> palette.accent
        highlighted -> palette.accent.copy(alpha = 0.16f)
        else -> palette.fieldBg
    }
    val fg = when {
        accentFill -> Color.White
        highlighted -> palette.accent
        else -> palette.textPrimary
    }
    val border = if (accentFill || highlighted) palette.accent else palette.border

    Row(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(6.dp))
            .border(1.dp, border, RoundedCornerShape(6.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .then(if (testTag.isNotEmpty()) Modifier.testTag(testTag) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = fg,
            modifier = Modifier.size(15.dp)
        )
        Text(
            text = label,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = fg
        )
    }
}

private fun sanitizeDecimalInput(raw: String, allowMinus: Boolean = false): String {
    val sb = StringBuilder()
    var hasDot = false
    raw.forEachIndexed { idx, ch ->
        when {
            ch.isDigit() -> sb.append(ch)
            ch == '.' && !hasDot -> {
                hasDot = true
                sb.append(ch)
            }
            ch == '-' && allowMinus && idx == 0 && sb.isEmpty() -> sb.append(ch)
        }
    }
    return sb.toString()
}
