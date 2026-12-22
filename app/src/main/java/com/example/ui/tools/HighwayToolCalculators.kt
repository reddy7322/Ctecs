package com.example.ui.tools

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.SmartFadeDivider
import com.example.ui.theme.isAppDarkTheme
import java.util.Locale
import kotlin.math.*

// ============================================================================
// 1. CHAINAGE CALCULATOR SCREEN
// ============================================================================
@Composable
fun ChainageCalculatorScreen(context: Context) {
    val projectInfo = LocalCalculatorProjectInfo.current
    val shareLauncher = LocalCalculationShareLauncher.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Card 1: From / To Chainage Distance Calculator
        var startCh by remember { mutableStateOf("177+000") }
        var endCh by remember { mutableStateOf("180+450") }
        val chRange = ChainageRangeUtils.evaluateRange(startCh, endCh)
        val isValidRange = chRange is ChainageRangeStatus.Valid
        val diffM = (chRange as? ChainageRangeStatus.Valid)?.lengthMeters ?: 0.0
        val midM = if (chRange is ChainageRangeStatus.Valid) {
            (chRange.fromMeters + chRange.toMeters) / 2.0
        } else 0.0

        val buildDistanceReport: () -> CalculationReportData = {
            val valid = chRange as? ChainageRangeStatus.Valid
            CalculationReportData(
                calculatorId = "chainage_distance",
                calculatorName = "Chainage Distance Calculator",
                projectInfo = projectInfo,
                fromChainage = valid?.fromFormatted,
                toChainage = valid?.toFormatted,
                stretchLengthLabel = if (valid != null) String.format(Locale.US, "%.1f m", diffM) else null,
                lengthSourceLabel = if (valid != null) "From Chainage" else null,
                primaryResultLabel = "Stretch Length",
                primaryResultValue = if (isValidRange) String.format(Locale.US, "%.1f m", diffM) else "—",
                secondaryResultLabel = "Midpoint CH",
                secondaryResultValue = if (isValidRange) formatMetersToChainage(midM) else "—",
                results = if (isValidRange) listOf(
                    ReportField("Stretch Length (m)", String.format(Locale.US, "%.1f m", diffM)),
                    ReportField("In Kilometers", String.format(Locale.US, "%.3f km", diffM / 1000.0)),
                    ReportField("Midpoint Chainage", formatMetersToChainage(midM))
                ) else emptyList()
            )
        }

        ToolSectionCard(
            title = "Chainage Distance Calculator",
            subtitle = "Calculate exact stretch length & midpoint between two chainages",
            icon = Icons.Default.Straighten
        ) {
            ChainageRangeFields(
                fromChainage = startCh,
                toChainage = endCh,
                onFromChainageChange = { startCh = it },
                onToChainageChange = { endCh = it },
                status = chRange,
                testTagPrefix = "ch_dist"
            )
            Spacer(modifier = Modifier.height(10.dp))
            ResultBox(
                onCopy = {
                    copyToolResult(
                        context,
                        if (isValidRange) {
                            "Chainage Distance: ${String.format(Locale.US, "%.1f m (%.3f km)", diffM, diffM / 1000.0)} | Midpoint: ${formatMetersToChainage(midM)}"
                        } else {
                            "Enter valid From and To chainages (To ≥ From)."
                        }
                    )
                },
                onShare = if (isValidRange && shareLauncher != null) {
                    { shareLauncher(CalculationReportRequest(buildDistanceReport(), buildDistanceReport)) }
                } else null,
                shareContentDescription = "Share Chainage Distance Calculation",
                shareTestTag = "ch_dist_share_button"
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Stretch Length", color = ToolColors.textSecondary, fontSize = 11.sp)
                        Text(
                            if (isValidRange) String.format(Locale.US, "%.1f m", diffM) else "—",
                            color = ToolColors.accentBlue,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("In Kilometers", color = ToolColors.textSecondary, fontSize = 11.sp)
                        Text(
                            if (isValidRange) String.format(Locale.US, "%.3f km", diffM / 1000.0) else "—",
                            color = ToolColors.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                        Text("Midpoint CH", color = ToolColors.textSecondary, fontSize = 11.sp)
                        Text(
                            if (isValidRange) formatMetersToChainage(midM) else "—",
                            color = ToolColors.accentGreen,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // Card 2: Chainage Offset Calculator (+ Add / - Subtract)
        var baseCh by remember { mutableStateOf("177+250") }
        var offsetMeters by remember { mutableStateOf("350") }
        var isAddition by remember { mutableStateOf(true) }
        val baseParsed = ChainageRangeUtils.parseStrictMeters(baseCh)
        val baseM = baseParsed.getOrNull() ?: 0.0
        val offsetM = offsetMeters.toDoubleOrNull() ?: 0.0
        val resultM = if (isAddition) baseM + offsetM else (baseM - offsetM).coerceAtLeast(0.0)
        val resultChFormatted = if (baseParsed.isSuccess) formatMetersToChainage(resultM) else "—"

        val buildOffsetReport: () -> CalculationReportData = {
            val baseFmt = baseParsed.getOrNull()?.let { ChainageRangeUtils.formatMeters(it) }
            CalculationReportData(
                calculatorId = "chainage_offset",
                calculatorName = "Chainage Offset Calculator",
                projectInfo = projectInfo,
                fromChainage = baseFmt,
                toChainage = resultChFormatted.takeIf { it != "—" },
                inputs = listOf(
                    ReportField("Reference CH", baseFmt ?: baseCh),
                    ReportField("Offset Distance", String.format(Locale.US, "%.1f m", offsetM)),
                    ReportField("Direction", if (isAddition) "+ Add Forward" else "- Subtract Backward")
                ),
                primaryResultLabel = "Resulting Chainage",
                primaryResultValue = resultChFormatted,
                results = listOf(
                    ReportField("Resulting Chainage", resultChFormatted),
                    ReportField("Offset Applied", String.format(Locale.US, "%s%.1f m", if (isAddition) "+" else "-", offsetM))
                )
            )
        }

        ToolSectionCard(
            title = "Chainage Offset Calculator",
            subtitle = "Add or subtract linear distance from a reference station",
            icon = Icons.Default.AddRoad
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ToolTextField(
                    value = baseCh,
                    onValueChange = { baseCh = ChainageRangeUtils.sanitizeTyping(it) },
                    label = "Reference CH",
                    modifier = Modifier.weight(1f),
                    isChainage = true
                )
                ToolTextField(
                    value = offsetMeters,
                    onValueChange = { offsetMeters = it },
                    label = "Offset Distance (m)",
                    modifier = Modifier.weight(1f)
                )
            }
            if (baseCh.isNotBlank() && baseParsed.isFailure) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = baseParsed.exceptionOrNull()?.message ?: "Invalid chainage format.",
                    color = ToolColors.accentRed,
                    fontSize = 11.sp
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ToolChoiceChip(
                    selected = isAddition,
                    label = "+ Add Forward",
                    onClick = { isAddition = true },
                    modifier = Modifier.weight(1f)
                )
                ToolChoiceChip(
                    selected = !isAddition,
                    label = "- Subtract Backward",
                    onClick = { isAddition = false },
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            ResultBox(
                onCopy = { copyToolResult(context, "Resulting Chainage: $resultChFormatted") },
                onShare = if (baseParsed.isSuccess && shareLauncher != null) {
                    { shareLauncher(CalculationReportRequest(buildOffsetReport(), buildOffsetReport)) }
                } else null,
                shareContentDescription = "Share Chainage Offset Calculation",
                shareTestTag = "ch_offset_share_button"
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Resulting Chainage", color = ToolColors.textSecondary, fontSize = 12.sp)
                    Text(
                        resultChFormatted,
                        color = ToolColors.accentGreen,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }
        }

        // Card 3: Chainage Station Interval Generator
        var intervalStartCh by remember { mutableStateOf("177+000") }
        var intervalEndCh by remember { mutableStateOf("177+500") }
        var stationIntervalM by remember { mutableStateOf("25") }
        var selectedSideOption by remember { mutableStateOf("Both") }

        val intervalRange = ChainageRangeUtils.evaluateRange(intervalStartCh, intervalEndCh)
        val intervalValid = intervalRange is ChainageRangeStatus.Valid
        val intervalStep = (stationIntervalM.toDoubleOrNull() ?: 25.0).coerceAtLeast(5.0)
        val minM = (intervalRange as? ChainageRangeStatus.Valid)?.fromMeters ?: 0.0
        val maxM = (intervalRange as? ChainageRangeStatus.Valid)?.toMeters ?: 0.0
        val stationCount = if (intervalValid && intervalStep > 0) (floor((maxM - minM) / intervalStep).toInt() + 1) else 0

        val previewStations = remember(intervalValid, minM, maxM, intervalStep, selectedSideOption) {
            if (!intervalValid) return@remember emptyList()
            val list = mutableListOf<String>()
            var cur = minM
            var count = 0
            while (cur <= maxM + 0.001 && count < 8) {
                list.add("${formatMetersToChainage(cur)} ($selectedSideOption)")
                cur += intervalStep
                count++
            }
            if (stationCount > 8) {
                list.add("... and ${stationCount - 8} more stations")
            }
            list
        }

        val buildIntervalReport: () -> CalculationReportData = {
            val valid = intervalRange as? ChainageRangeStatus.Valid
            CalculationReportData(
                calculatorId = "station_interval",
                calculatorName = "Station Interval Generator",
                projectInfo = projectInfo,
                fromChainage = valid?.fromFormatted,
                toChainage = valid?.toFormatted,
                stretchLengthLabel = valid?.let { ChainageRangeUtils.formatLengthWithUnit(it.lengthMeters) },
                lengthSourceLabel = if (valid != null) "From Chainage" else null,
                inputs = listOf(
                    ReportField("Interval", String.format(Locale.US, "%.1f m", intervalStep)),
                    ReportField("Side", selectedSideOption)
                ),
                primaryResultLabel = "Total Stations",
                primaryResultValue = "$stationCount Peg Points",
                results = listOf(
                    ReportField("Total Stations", "$stationCount Peg Points"),
                    ReportField("Sample Stations", previewStations.take(4).joinToString(" • "))
                )
            )
        }

        ToolSectionCard(
            title = "Station Interval Generator",
            subtitle = "Generate highway survey / cross-section stationing at set intervals",
            icon = Icons.Default.LinearScale
        ) {
            ChainageRangeFields(
                fromChainage = intervalStartCh,
                toChainage = intervalEndCh,
                onFromChainageChange = { intervalStartCh = it },
                onToChainageChange = { intervalEndCh = it },
                status = intervalRange,
                fromLabel = "From Station",
                toLabel = "To Station",
                testTagPrefix = "ch_interval"
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                ToolTextField(value = stationIntervalM, onValueChange = { stationIntervalM = it }, label = "Interval (m)", modifier = Modifier.weight(1f))
                listOf("LHS", "RHS", "Both").forEach { side ->
                    ToolChoiceChip(
                        selected = selectedSideOption == side,
                        onClick = { selectedSideOption = side },
                        text = side,
                        modifier = Modifier.weight(0.7f)
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            ResultBox(
                onCopy = {
                    val fullList = buildString {
                        var cur = minM
                        while (intervalValid && cur <= maxM + 0.001) {
                            appendLine("${formatMetersToChainage(cur)} [$selectedSideOption]")
                            cur += intervalStep
                        }
                    }
                    copyToolResult(context, "Highway Stations (Interval ${intervalStep}m):\n$fullList")
                },
                onShare = if (intervalValid && shareLauncher != null) {
                    { shareLauncher(CalculationReportRequest(buildIntervalReport(), buildIntervalReport)) }
                } else null,
                shareContentDescription = "Share Station Interval Report",
                shareTestTag = "ch_interval_share_button"
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Total Stations", color = ToolColors.textSecondary, fontSize = 11.sp)
                        Text(if (intervalValid) "$stationCount Peg Points" else "—", color = ToolColors.accentBlue, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                    Text(
                        if (intervalValid) previewStations.joinToString(" • ") else "Enter valid From & To stations",
                        color = ToolColors.textPrimary,
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(84.dp))
    }
}

// ============================================================================
// 2. DISTANCE & GRADIENT CALCULATOR SCREEN
// ============================================================================
@Composable
fun DistanceGradientCalculatorScreen(context: Context) {
    val projectInfo = LocalCalculatorProjectInfo.current
    val shareLauncher = LocalCalculationShareLauncher.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Card 1: Longitudinal Gradient & Slope Calculator
        var gradFromCh by remember { mutableStateOf("") }
        var gradToCh by remember { mutableStateOf("") }
        var startRl by remember { mutableStateOf("245.500") }
        var endRl by remember { mutableStateOf("248.250") }
        var horizDist by remember { mutableStateOf("110") }

        val gradRange = ChainageRangeUtils.evaluateRange(gradFromCh, gradToCh)
        val rl1 = startRl.toDoubleOrNull() ?: 0.0
        val rl2 = endRl.toDoubleOrNull() ?: 0.0
        val runM = ChainageRangeUtils.resolveEffectiveLength(gradRange, horizDist).takeIf { it > 0.0 } ?: 1.0
        val riseM = rl2 - rl1
        val absRise = abs(riseM)
        val gradientPct = if (runM > 0) (riseM / runM) * 100.0 else 0.0
        val slopeRatio = if (absRise > 0.0001) runM / absRise else 0.0
        val slopeDeg = if (runM > 0) Math.toDegrees(atan(absRise / runM)) else 0.0
        val inclinedLength = sqrt(runM * runM + riseM * riseM)

        val buildGradReport: () -> CalculationReportData = {
            val valid = gradRange as? ChainageRangeStatus.Valid
            CalculationReportData(
                calculatorId = "longitudinal_gradient",
                calculatorName = "Longitudinal Gradient Calculator",
                projectInfo = projectInfo,
                fromChainage = valid?.fromFormatted,
                toChainage = valid?.toFormatted,
                stretchLengthLabel = ChainageRangeUtils.formatLengthWithUnit(runM),
                lengthSourceLabel = ChainageRangeUtils.resolveLengthSourceLabel(gradRange),
                inputs = listOf(
                    ReportField("Start RL", String.format(Locale.US, "%.3f m", rl1)),
                    ReportField("End RL", String.format(Locale.US, "%.3f m", rl2))
                ),
                primaryResultLabel = "Gradient (%)",
                primaryResultValue = String.format(Locale.US, "%+.2f%%", gradientPct),
                secondaryResultLabel = "Slope Ratio",
                secondaryResultValue = if (slopeRatio > 0) String.format(Locale.US, "1 in %.1f", slopeRatio) else "Flat",
                results = listOf(
                    ReportField("Vertical ΔH", String.format(Locale.US, "%+.3f m", riseM)),
                    ReportField("Slope Angle", String.format(Locale.US, "%.2f°", slopeDeg)),
                    ReportField("Inclined Length", String.format(Locale.US, "%.2f m", inclinedLength))
                )
            )
        }

        ToolSectionCard(
            title = "Longitudinal Gradient & Slope Calculator",
            subtitle = "Compute longitudinal slope %, 1:N ratio, angle & inclined length",
            icon = Icons.Default.Terrain
        ) {
            ChainageRangeFields(
                fromChainage = gradFromCh,
                toChainage = gradToCh,
                onFromChainageChange = { gradFromCh = it },
                onToChainageChange = { gradToCh = it },
                status = gradRange,
                testTagPrefix = "grad"
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ToolTextField(
                    value = startRl,
                    onValueChange = { startRl = it },
                    label = "Start RL (m)",
                    modifier = Modifier.weight(1f)
                )
                ToolTextField(
                    value = endRl,
                    onValueChange = { endRl = it },
                    label = "End RL (m)",
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            SyncedLengthTextField(
                manualLength = horizDist,
                onManualLengthChange = { horizDist = it },
                chainageStatus = gradRange,
                manualLabel = "Horizontal Distance / Run (m)",
                autoLabel = "Horizontal Run (m) · Auto",
                testTag = "grad_length_input",
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(10.dp))
            ResultBox(
                onCopy = {
                    copyToolResult(
                        context,
                        String.format(
                            Locale.US,
                            "Gradient: %+.2f%% (1 in %.1f) | Elev Diff: %+.3f m | Inclined Length: %.2f m",
                            gradientPct,
                            slopeRatio,
                            riseM,
                            inclinedLength
                        )
                    )
                },
                onShare = shareLauncher?.let { launcher ->
                    { launcher(CalculationReportRequest(buildGradReport(), buildGradReport)) }
                },
                shareContentDescription = "Share Gradient Calculation",
                shareTestTag = "grad_share_button"
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Gradient (%)", color = ToolColors.textSecondary, fontSize = 11.sp)
                            Text(
                                String.format(
                                    Locale.US,
                                    "%+.2f%% (%s)",
                                    gradientPct,
                                    if (riseM >= 0) "Rise" else "Fall"
                                ),
                                color = if (abs(gradientPct) <= 5.0) ToolColors.accentGreen else ToolColors.accentOrange,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                        }
                        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                            Text("Slope Ratio (1 : N)", color = ToolColors.textSecondary, fontSize = 11.sp)
                            Text(
                                if (slopeRatio > 0) String.format(Locale.US, "1 in %.1f", slopeRatio) else "Flat",
                                color = ToolColors.accentBlue,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                        }
                    }
                    SmartFadeDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            String.format(Locale.US, "Vertical ΔH: %+.3f m", riseM),
                            color = ToolColors.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            String.format(Locale.US, "Angle: %.2f°", slopeDeg),
                            color = ToolColors.textSecondary,
                            fontSize = 12.sp
                        )
                        Text(
                            String.format(Locale.US, "Slope Len: %.2f m", inclinedLength),
                            color = ToolColors.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }

        // Card 2: Interpolated Level at Intermediate Distance
        var interpFromCh by remember { mutableStateOf("") }
        var interpToCh by remember { mutableStateOf("") }
        var baseElevation by remember { mutableStateOf("245.500") }
        var gradePercent by remember { mutableStateOf("2.5") }
        var targetDist by remember { mutableStateOf("60") }

        val interpRange = ChainageRangeUtils.evaluateRange(interpFromCh, interpToCh)
        val bEl = baseElevation.toDoubleOrNull() ?: 0.0
        val gPct = gradePercent.toDoubleOrNull() ?: 0.0
        val tDist = ChainageRangeUtils.resolveEffectiveLength(interpRange, targetDist)
        val deltaZ = (gPct / 100.0) * tDist
        val targetRl = bEl + deltaZ

        val buildInterpReport: () -> CalculationReportData = {
            val valid = interpRange as? ChainageRangeStatus.Valid
            CalculationReportData(
                calculatorId = "grade_interpolation",
                calculatorName = "Grade Level Interpolation",
                projectInfo = projectInfo,
                fromChainage = valid?.fromFormatted,
                toChainage = valid?.toFormatted,
                stretchLengthLabel = ChainageRangeUtils.formatLengthWithUnit(tDist),
                lengthSourceLabel = ChainageRangeUtils.resolveLengthSourceLabel(interpRange),
                inputs = listOf(
                    ReportField("Start RL", String.format(Locale.US, "%.3f m", bEl)),
                    ReportField("Gradient", String.format(Locale.US, "%+.2f%%", gPct))
                ),
                primaryResultLabel = "Interpolated Design RL",
                primaryResultValue = String.format(Locale.US, "%.3f m", targetRl),
                secondaryResultLabel = "Elevation Change ΔH",
                secondaryResultValue = String.format(Locale.US, "%+.3f m", deltaZ),
                results = listOf(
                    ReportField("Elevation Change (ΔH)", String.format(Locale.US, "%+.3f m", deltaZ)),
                    ReportField("Interpolated Design RL", String.format(Locale.US, "%.3f m", targetRl))
                )
            )
        }

        ToolSectionCard(
            title = "Grade Level Interpolation Calculator",
            subtitle = "Find design Reduced Level (RL) at any distance along a uniform gradient",
            icon = Icons.Default.Timeline
        ) {
            ChainageRangeFields(
                fromChainage = interpFromCh,
                toChainage = interpToCh,
                onFromChainageChange = { interpFromCh = it },
                onToChainageChange = { interpToCh = it },
                status = interpRange,
                testTagPrefix = "grade_interp"
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ToolTextField(
                    value = baseElevation,
                    onValueChange = { baseElevation = it },
                    label = "Start RL (m)",
                    modifier = Modifier.weight(1f)
                )
                ToolTextField(
                    value = gradePercent,
                    onValueChange = { gradePercent = it },
                    label = "Gradient (+/- %)",
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            SyncedLengthTextField(
                manualLength = targetDist,
                onManualLengthChange = { targetDist = it },
                chainageStatus = interpRange,
                manualLabel = "Distance from Start (m)",
                autoLabel = "Distance (m) · Auto",
                testTag = "grade_interp_length_input",
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(10.dp))
            ResultBox(
                onCopy = {
                    copyToolResult(
                        context,
                        String.format(Locale.US, "Design RL at %.1fm: %.3f m (ΔH: %+.3f m)", tDist, targetRl, deltaZ)
                    )
                },
                onShare = shareLauncher?.let { launcher ->
                    { launcher(CalculationReportRequest(buildInterpReport(), buildInterpReport)) }
                },
                shareContentDescription = "Share Grade Interpolation Calculation",
                shareTestTag = "grade_interp_share_button"
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Elevation Change (ΔH)", color = ToolColors.textSecondary, fontSize = 11.sp)
                        Text(
                            String.format(Locale.US, "%+.3f m", deltaZ),
                            color = ToolColors.textPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp
                        )
                    }
                    Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                        Text("Interpolated Design RL", color = ToolColors.textSecondary, fontSize = 11.sp)
                        Text(
                            String.format(Locale.US, "%.3f m", targetRl),
                            color = ToolColors.accentGreen,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 18.sp
                        )
                    }
                }
            }
        }

        // Card 3: IRC:73 / IRC:SP:84 Camber & Superelevation Calculator
        var pavementType by remember { mutableStateOf("Bituminous (2.5%)") }
        var isTwoWayCrown by remember { mutableStateOf(true) }
        var carriagewayW by remember { mutableStateOf("7.0") }
        var designSpeed by remember { mutableStateOf("80") } // km/h
        var curveRad by remember { mutableStateOf("400") } // m

        val camberPct = when {
            pavementType.contains("2.0") -> 2.0
            pavementType.contains("3.0") -> 3.0
            else -> 2.5
        }
        val roadW = carriagewayW.toDoubleOrNull() ?: 7.0
        val effectiveW = if (isTwoWayCrown) roadW / 2.0 else roadW
        val crownDropM = effectiveW * (camberPct / 100.0)
        val crownDropMm = crownDropM * 1000.0
        val vSpeed = designSpeed.toDoubleOrNull() ?: 80.0
        val rCurve = curveRad.toDoubleOrNull() ?: 400.0
        val calculatedE = if (rCurve > 0) (vSpeed * vSpeed) / (225.0 * rCurve) else 0.0
        val ePct = calculatedE * 100.0
        val maxEPlain = 7.0
        val finalEPct = min(ePct, maxEPlain)

        val buildCamberReport: () -> CalculationReportData = {
            CalculationReportData(
                calculatorId = "camber_superelevation",
                calculatorName = "Camber & Superelevation",
                morthClause = "IRC:73 / IRC:SP:84 • MoRTH Table 100-1",
                projectInfo = projectInfo,
                inputs = listOf(
                    ReportField("Pavement Type", pavementType),
                    ReportField("Crown Type", if (isTwoWayCrown) "Center Crown (W/2)" else "Unidirectional"),
                    ReportField("Carriageway Width", String.format(Locale.US, "%.2f m", roadW)),
                    ReportField("Design Speed V", String.format(Locale.US, "%.0f km/h", vSpeed)),
                    ReportField("Curve Radius R", String.format(Locale.US, "%.1f m", rCurve))
                ),
                primaryResultLabel = "Superelevation e",
                primaryResultValue = String.format(Locale.US, "%.2f%%", ePct),
                secondaryResultLabel = "Crown Drop / Raise",
                secondaryResultValue = String.format(Locale.US, "%.0f mm", crownDropMm),
                results = listOf(
                    ReportField("Effective Slope Width", String.format(Locale.US, "%.2f m", effectiveW)),
                    ReportField("Crown Drop", String.format(Locale.US, "%.0f mm (%.3f m)", crownDropMm, crownDropM)),
                    ReportField("Design e (Max 7%)", String.format(Locale.US, "%.2f%%", finalEPct)),
                    ReportField("IRC:73 Check", if (ePct <= 7.0) "Complies (≤ 7%)" else "Capped at 7.0%")
                )
            )
        }

        ToolSectionCard(
            title = "Camber & Superelevation (IRC:73 / IRC:SP:84)",
            subtitle = "MoRTH Table 100-1 Camber & IRC:73 Curve Superelevation e = V² / (225*R)",
            icon = Icons.Default.AltRoute
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Bituminous (2.5%)", "Concrete (2.0%)", "WMM/GSB (3.0%)").forEach { pt ->
                    ToolChoiceChip(
                        selected = pavementType == pt,
                        onClick = { pavementType = pt },
                        text = pt.substringBefore(" "),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ToolChoiceChip(
                    selected = isTwoWayCrown,
                    onClick = { isTwoWayCrown = true },
                    text = "Center Crown (W/2)",
                    modifier = Modifier.weight(1f)
                )
                ToolChoiceChip(
                    selected = !isTwoWayCrown,
                    onClick = { isTwoWayCrown = false },
                    text = "Unidirectional (Full W)",
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ToolTextField(value = carriagewayW, onValueChange = { carriagewayW = it }, label = "Carriageway Width (m)", modifier = Modifier.weight(1f))
                ToolTextField(value = designSpeed, onValueChange = { designSpeed = it }, label = "Design Speed V (km/h)", modifier = Modifier.weight(1f))
                ToolTextField(value = curveRad, onValueChange = { curveRad = it }, label = "Radius R (m)", modifier = Modifier.weight(1f))
            }
            Spacer(modifier = Modifier.height(10.dp))
            ResultBox(
                onCopy = {
                    copyToolResult(
                        context,
                        "Camber: $camberPct% (Slope W: ${String.format(Locale.US, "%.2fm", effectiveW)}, Drop: ${String.format(Locale.US, "%.0f mm", crownDropMm)}) | Superelevation e: ${String.format(Locale.US, "%.2f%%", ePct)} (Max Plain 7%: ${String.format(Locale.US, "%.2f%%", finalEPct)})"
                    )
                },
                onShare = shareLauncher?.let { launcher ->
                    { launcher(CalculationReportRequest(buildCamberReport(), buildCamberReport)) }
                },
                shareContentDescription = "Share Camber and Superelevation Calculation",
                shareTestTag = "camber_share_button"
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column {
                            Text("Crown Drop / Raise", color = ToolColors.textSecondary, fontSize = 11.sp)
                            Text(String.format(Locale.US, "%.0f mm (%.3f m)", crownDropMm, crownDropM), color = ToolColors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        }
                        Column {
                            Text("Superelevation e", color = ToolColors.textSecondary, fontSize = 11.sp)
                            Text(String.format(Locale.US, "%.2f%%", ePct), color = ToolColors.accentBlue, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("Max Allowable (7%)", color = ToolColors.textSecondary, fontSize = 11.sp)
                            Text(
                                if (ePct <= 7.0) "Complies (≤ 7%)" else "Capped at 7.0%",
                                color = if (ePct <= 7.0) ToolColors.accentGreen else ToolColors.accentOrange,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    SmartFadeDivider()
                    Text(
                        text = "Effective Slope Width: ${String.format(Locale.US, "%.2f m", effectiveW)} • Type: ${if (isTwoWayCrown) "Dual Slope Crown" else "Single Sloped Carriageway"}",
                        color = ToolColors.textSecondary,
                        fontSize = 11.sp
                    )
                }
            }
        }

        // Card 4: GPS Coordinate Distance & Forward Azimuth / Bearing Calculator
        var lat1Str by remember { mutableStateOf("18.5204") }
        var lon1Str by remember { mutableStateOf("73.8567") }
        var lat2Str by remember { mutableStateOf("18.5310") }
        var lon2Str by remember { mutableStateOf("73.8645") }

        val lat1 = lat1Str.toDoubleOrNull() ?: 0.0
        val lon1 = lon1Str.toDoubleOrNull() ?: 0.0
        val lat2 = lat2Str.toDoubleOrNull() ?: 0.0
        val lon2 = lon2Str.toDoubleOrNull() ?: 0.0

        val phi1 = Math.toRadians(lat1)
        val phi2 = Math.toRadians(lat2)
        val deltaPhi = Math.toRadians(lat2 - lat1)
        val deltaLambda = Math.toRadians(lon2 - lon1)
        val aHaversine = sin(deltaPhi / 2.0).pow(2.0) + cos(phi1) * cos(phi2) * sin(deltaLambda / 2.0).pow(2.0)
        val cHaversine = 2.0 * atan2(sqrt(aHaversine), sqrt(1.0 - aHaversine))
        val earthRadiusM = 6371000.0
        val gpsDistM = earthRadiusM * cHaversine

        val yAz = sin(deltaLambda) * cos(phi2)
        val xAz = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(deltaLambda)
        val bearingDeg = (Math.toDegrees(atan2(yAz, xAz)) + 360.0) % 360.0

        val buildGpsDistReport: () -> CalculationReportData = {
            CalculationReportData(
                calculatorId = "gps_distance_bearing",
                calculatorName = "GPS Distance & Bearing",
                projectInfo = projectInfo,
                inputs = listOf(
                    ReportField("Point 1", "$lat1Str, $lon1Str"),
                    ReportField("Point 2", "$lat2Str, $lon2Str")
                ),
                primaryResultLabel = "GPS Distance",
                primaryResultValue = String.format(Locale.US, "%.1f m", gpsDistM),
                secondaryResultLabel = "Forward Azimuth",
                secondaryResultValue = String.format(Locale.US, "%.1f°", bearingDeg),
                results = listOf(
                    ReportField("In Kilometers", String.format(Locale.US, "%.3f km", gpsDistM / 1000.0)),
                    ReportField("Forward Azimuth", String.format(Locale.US, "%.1f°", bearingDeg))
                )
            )
        }

        ToolSectionCard(
            title = "GPS Distance & Azimuth / Bearing Calculator",
            subtitle = "Great circle Haversine distance and forward bearing angle between coordinates",
            icon = Icons.Default.Explore
        ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ToolTextField(value = lat1Str, onValueChange = { lat1Str = it }, label = "Point 1 Lat", modifier = Modifier.weight(1f))
                ToolTextField(value = lon1Str, onValueChange = { lon1Str = it }, label = "Point 1 Lon", modifier = Modifier.weight(1f))
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ToolTextField(value = lat2Str, onValueChange = { lat2Str = it }, label = "Point 2 Lat", modifier = Modifier.weight(1f))
                ToolTextField(value = lon2Str, onValueChange = { lon2Str = it }, label = "Point 2 Lon", modifier = Modifier.weight(1f))
            }
            Spacer(modifier = Modifier.height(10.dp))
            ResultBox(
                onCopy = {
                    copyToolResult(
                        context,
                        "GPS Distance: ${String.format(Locale.US, "%.1f m (%.3f km)", gpsDistM, gpsDistM / 1000.0)} | Bearing: ${String.format(Locale.US, "%.1f°", bearingDeg)}"
                    )
                },
                onShare = shareLauncher?.let { launcher ->
                    { launcher(CalculationReportRequest(buildGpsDistReport(), buildGpsDistReport)) }
                },
                shareContentDescription = "Share GPS Distance Calculation",
                shareTestTag = "gps_dist_share_button"
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column {
                        Text("GPS Distance", color = ToolColors.textSecondary, fontSize = 11.sp)
                        Text(String.format(Locale.US, "%.1f m", gpsDistM), color = ToolColors.accentBlue, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                    Column {
                        Text("In Kilometers", color = ToolColors.textSecondary, fontSize = 11.sp)
                        Text(String.format(Locale.US, "%.3f km", gpsDistM / 1000.0), color = ToolColors.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Column {
                        Text("Forward Azimuth", color = ToolColors.textSecondary, fontSize = 11.sp)
                        Text(String.format(Locale.US, "%.1f°", bearingDeg), color = ToolColors.accentGreen, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(84.dp))
    }
}

// ============================================================================
// 3. AREA CALCULATOR SCREEN
// ============================================================================
@Composable
fun AreaCalculatorScreen(context: Context) {
    val projectInfo = LocalCalculatorProjectInfo.current
    val shareLauncher = LocalCalculationShareLauncher.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Card 1: Carriageway / Pavement Area Calculator
        var areaFromCh by remember { mutableStateOf("") }
        var areaToCh by remember { mutableStateOf("") }
        var areaLen by remember { mutableStateOf("250") }
        var areaWid by remember { mutableStateOf("10.5") }

        val areaRange = ChainageRangeUtils.evaluateRange(areaFromCh, areaToCh)
        val l = ChainageRangeUtils.resolveEffectiveLength(areaRange, areaLen)
        val w = areaWid.toDoubleOrNull() ?: 0.0
        val sqm = l * w
        val sqFt = sqm * 10.7639
        val sqYd = sqm * 1.19599
        val hectares = sqm / 10000.0

        val buildAreaReport: () -> CalculationReportData = {
            val valid = areaRange as? ChainageRangeStatus.Valid
            CalculationReportData(
                calculatorId = "area_carriageway",
                calculatorName = "Carriageway Area Calculator",
                projectInfo = projectInfo,
                fromChainage = valid?.fromFormatted,
                toChainage = valid?.toFormatted,
                stretchLengthLabel = ChainageRangeUtils.formatLengthWithUnit(l),
                lengthSourceLabel = ChainageRangeUtils.resolveLengthSourceLabel(areaRange),
                inputs = listOf(
                    ReportField("Paving Width", String.format(Locale.US, "%.2f m", w))
                ),
                primaryResultLabel = "Surface Area (m²)",
                primaryResultValue = String.format(Locale.US, "%,.2f m²", sqm),
                secondaryResultLabel = "Hectares",
                secondaryResultValue = String.format(Locale.US, "%.4f ha", hectares),
                results = listOf(
                    ReportField("Sq. Yards", String.format(Locale.US, "%,.2f sq.yd", sqYd)),
                    ReportField("Sq. Feet", String.format(Locale.US, "%,.1f sq.ft", sqFt)),
                    ReportField("Hectares", String.format(Locale.US, "%.4f ha", hectares))
                )
            )
        }

        ToolSectionCard(
            title = "Carriageway & Paving Area Calculator",
            subtitle = "Compute surface area in m², sq.yd, sq.ft & hectares",
            icon = Icons.Default.SquareFoot
        ) {
            ChainageRangeFields(
                fromChainage = areaFromCh,
                toChainage = areaToCh,
                onFromChainageChange = { areaFromCh = it },
                onToChainageChange = { areaToCh = it },
                status = areaRange,
                testTagPrefix = "area"
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SyncedLengthTextField(
                    manualLength = areaLen,
                    onManualLengthChange = { areaLen = it },
                    chainageStatus = areaRange,
                    manualLabel = "Stretch Length (m)",
                    autoLabel = "Length (m) · Auto",
                    testTag = "area_length_input",
                    modifier = Modifier.weight(1f)
                )
                ToolTextField(
                    value = areaWid,
                    onValueChange = { areaWid = it },
                    label = "Paving Width (m)",
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            ResultBox(
                onCopy = {
                    copyToolResult(
                        context,
                        String.format(Locale.US, "Area: %.2f m² | %.2f sq.yd | %.4f ha", sqm, sqYd, hectares)
                    )
                },
                onShare = shareLauncher?.let { launcher ->
                    { launcher(CalculationReportRequest(buildAreaReport(), buildAreaReport)) }
                },
                shareContentDescription = "Share Area Calculation",
                shareTestTag = "area_share_button"
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Area (m²)", color = ToolColors.textSecondary, fontSize = 11.sp)
                            Text(
                                String.format(Locale.US, "%,.2f m²", sqm),
                                color = ToolColors.accentBlue,
                                fontWeight = FontWeight.Bold,
                                fontSize = 17.sp
                            )
                        }
                        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                            Text("Hectares (ha)", color = ToolColors.textSecondary, fontSize = 11.sp)
                            Text(
                                String.format(Locale.US, "%.4f ha", hectares),
                                color = ToolColors.accentGreen,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                        }
                    }
                    SmartFadeDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            String.format(Locale.US, "Sq. Yards: %,.2f sq.yd", sqYd),
                            color = ToolColors.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            String.format(Locale.US, "Sq. Feet: %,.1f sq.ft", sqFt),
                            color = ToolColors.textSecondary,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }

        // Card 2: Trapezoidal / Variable Width Area Calculator
        var taperFromCh by remember { mutableStateOf("") }
        var taperToCh by remember { mutableStateOf("") }
        var widthStart by remember { mutableStateOf("7.0") }
        var widthEnd by remember { mutableStateOf("10.5") }
        var trapLength by remember { mutableStateOf("120") }

        val taperRange = ChainageRangeUtils.evaluateRange(taperFromCh, taperToCh)
        val w1 = widthStart.toDoubleOrNull() ?: 0.0
        val w2 = widthEnd.toDoubleOrNull() ?: 0.0
        val tl = ChainageRangeUtils.resolveEffectiveLength(taperRange, trapLength)
        val meanWidth = (w1 + w2) / 2.0
        val trapArea = meanWidth * tl

        val buildTaperReport: () -> CalculationReportData = {
            val valid = taperRange as? ChainageRangeStatus.Valid
            CalculationReportData(
                calculatorId = "area_taper",
                calculatorName = "Tapered Width Area Calculator",
                projectInfo = projectInfo,
                fromChainage = valid?.fromFormatted,
                toChainage = valid?.toFormatted,
                stretchLengthLabel = ChainageRangeUtils.formatLengthWithUnit(tl),
                lengthSourceLabel = ChainageRangeUtils.resolveLengthSourceLabel(taperRange),
                inputs = listOf(
                    ReportField("Start Width W1", String.format(Locale.US, "%.2f m", w1)),
                    ReportField("End Width W2", String.format(Locale.US, "%.2f m", w2))
                ),
                primaryResultLabel = "Total Surface Area",
                primaryResultValue = String.format(Locale.US, "%,.2f m²", trapArea),
                secondaryResultLabel = "Mean Width",
                secondaryResultValue = String.format(Locale.US, "%.2f m", meanWidth),
                results = listOf(
                    ReportField("Mean Width", String.format(Locale.US, "%.2f m", meanWidth)),
                    ReportField("Total Surface Area", String.format(Locale.US, "%,.2f m²", trapArea))
                )
            )
        }

        ToolSectionCard(
            title = "Transition / Tapered Width Area Calculator",
            subtitle = "Calculate area for flaring, toll plaza tapers & extra widening",
            icon = Icons.Default.CropFree
        ) {
            ChainageRangeFields(
                fromChainage = taperFromCh,
                toChainage = taperToCh,
                onFromChainageChange = { taperFromCh = it },
                onToChainageChange = { taperToCh = it },
                status = taperRange,
                testTagPrefix = "taper_area"
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ToolTextField(
                    value = widthStart,
                    onValueChange = { widthStart = it },
                    label = "Start Width W1 (m)",
                    modifier = Modifier.weight(1f)
                )
                ToolTextField(
                    value = widthEnd,
                    onValueChange = { widthEnd = it },
                    label = "End Width W2 (m)",
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            SyncedLengthTextField(
                manualLength = trapLength,
                onManualLengthChange = { trapLength = it },
                chainageStatus = taperRange,
                manualLabel = "Transition Length (m)",
                autoLabel = "Transition Length (m) · Auto",
                testTag = "taper_area_length_input",
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(10.dp))
            ResultBox(
                onCopy = {
                    copyToolResult(
                        context,
                        String.format(Locale.US, "Taper Area: %.2f m² (Mean Width: %.2f m)", trapArea, meanWidth)
                    )
                },
                onShare = shareLauncher?.let { launcher ->
                    { launcher(CalculationReportRequest(buildTaperReport(), buildTaperReport)) }
                },
                shareContentDescription = "Share Tapered Area Calculation",
                shareTestTag = "taper_area_share_button"
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Mean Width", color = ToolColors.textSecondary, fontSize = 11.sp)
                        Text(
                            String.format(Locale.US, "%.2f m", meanWidth),
                            color = ToolColors.textPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp
                        )
                    }
                    Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                        Text("Total Surface Area", color = ToolColors.textSecondary, fontSize = 11.sp)
                        Text(
                            String.format(Locale.US, "%,.2f m²", trapArea),
                            color = ToolColors.accentGreen,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 18.sp
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(84.dp))
    }
}

// ============================================================================
// 4. VOLUME CALCULATOR SCREEN
// ============================================================================
@Composable
fun VolumeCalculatorScreen(context: Context) {
    val projectInfo = LocalCalculatorProjectInfo.current
    val shareLauncher = LocalCalculationShareLauncher.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Card 1: Rectangular Layer Volume Calculator
        var volFromCh by remember { mutableStateOf("") }
        var volToCh by remember { mutableStateOf("") }
        var volLen by remember { mutableStateOf("200") }
        var volWid by remember { mutableStateOf("10.5") }
        var volThickMm by remember { mutableStateOf("200") }

        val volRange = ChainageRangeUtils.evaluateRange(volFromCh, volToCh)
        val vl = ChainageRangeUtils.resolveEffectiveLength(volRange, volLen)
        val vw = volWid.toDoubleOrNull() ?: 0.0
        val vt = (volThickMm.toDoubleOrNull() ?: 0.0) / 1000.0
        val cum = vl * vw * vt
        val looseCum = cum * 1.25
        val cft = cum * 35.3147

        val buildVolReport: () -> CalculationReportData = {
            val valid = volRange as? ChainageRangeStatus.Valid
            CalculationReportData(
                calculatorId = "layer_volume",
                calculatorName = "Pavement Layer Volume",
                projectInfo = projectInfo,
                fromChainage = valid?.fromFormatted,
                toChainage = valid?.toFormatted,
                stretchLengthLabel = ChainageRangeUtils.formatLengthWithUnit(vl),
                lengthSourceLabel = ChainageRangeUtils.resolveLengthSourceLabel(volRange),
                inputs = listOf(
                    ReportField("Width", String.format(Locale.US, "%.2f m", vw)),
                    ReportField("Compacted Thickness", String.format(Locale.US, "%s mm", volThickMm.ifBlank { "0" }))
                ),
                primaryResultLabel = "Compacted Volume",
                primaryResultValue = String.format(Locale.US, "%,.2f m³", cum),
                secondaryResultLabel = "Loose Volume (+25%)",
                secondaryResultValue = String.format(Locale.US, "%,.2f m³", looseCum),
                results = listOf(
                    ReportField("Compacted Volume", String.format(Locale.US, "%,.2f m³", cum)),
                    ReportField("Loose Volume (+25%)", String.format(Locale.US, "%,.2f m³", looseCum)),
                    ReportField("Cubic Feet", String.format(Locale.US, "%,.1f cft", cft))
                )
            )
        }

        ToolSectionCard(
            title = "Pavement Layer Volume Calculator",
            subtitle = "Compacted & loose volume for GSB, WMM, DLC, PQC & structural layers",
            icon = Icons.Default.ViewInAr
        ) {
            ChainageRangeFields(
                fromChainage = volFromCh,
                toChainage = volToCh,
                onFromChainageChange = { volFromCh = it },
                onToChainageChange = { volToCh = it },
                status = volRange,
                testTagPrefix = "vol"
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SyncedLengthTextField(
                    manualLength = volLen,
                    onManualLengthChange = { volLen = it },
                    chainageStatus = volRange,
                    manualLabel = "Length (m)",
                    autoLabel = "Length (m) · Auto",
                    testTag = "vol_length_input",
                    modifier = Modifier.weight(1f)
                )
                ToolTextField(
                    value = volWid,
                    onValueChange = { volWid = it },
                    label = "Width (m)",
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            ToolTextField(
                value = volThickMm,
                onValueChange = { volThickMm = it },
                label = "Compacted Thickness (mm)",
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(10.dp))
            ResultBox(
                onCopy = {
                    copyToolResult(
                        context,
                        String.format(Locale.US, "Compacted Vol: %.2f m³ | Loose Vol: %.2f m³ | %.1f cft", cum, looseCum, cft)
                    )
                },
                onShare = shareLauncher?.let { launcher ->
                    { launcher(CalculationReportRequest(buildVolReport(), buildVolReport)) }
                },
                shareContentDescription = "Share Layer Volume Calculation",
                shareTestTag = "vol_share_button"
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Compacted Volume", color = ToolColors.textSecondary, fontSize = 11.sp)
                            Text(
                                String.format(Locale.US, "%,.2f m³", cum),
                                color = ToolColors.accentBlue,
                                fontWeight = FontWeight.Bold,
                                fontSize = 17.sp
                            )
                        }
                        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                            Text("Loose Volume (+25%)", color = ToolColors.textSecondary, fontSize = 11.sp)
                            Text(
                                String.format(Locale.US, "%,.2f m³", looseCum),
                                color = ToolColors.accentGreen,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                        }
                    }
                    SmartFadeDivider()
                    Text(
                        String.format(Locale.US, "Cubic Feet: %,.1f cft", cft),
                        color = ToolColors.textSecondary,
                        fontSize = 12.sp
                    )
                }
            }
        }

        // Card 2: Embankment / Trapezoidal Earthwork Volume Calculator
        var embFromCh by remember { mutableStateOf("") }
        var embToCh by remember { mutableStateOf("") }
        var topWidth by remember { mutableStateOf("12.0") }
        var avgHeight by remember { mutableStateOf("2.5") }
        var sideSlope by remember { mutableStateOf("2.0") }
        var embLength by remember { mutableStateOf("100") }

        val embRange = ChainageRangeUtils.evaluateRange(embFromCh, embToCh)
        val b = topWidth.toDoubleOrNull() ?: 0.0
        val h = avgHeight.toDoubleOrNull() ?: 0.0
        val s = sideSlope.toDoubleOrNull() ?: 0.0
        val el = ChainageRangeUtils.resolveEffectiveLength(embRange, embLength)
        val baseWidth = b + 2.0 * s * h
        val crossSectionArea = (b + s * h) * h
        val earthworkVol = crossSectionArea * el

        val buildEmbVolReport: () -> CalculationReportData = {
            val valid = embRange as? ChainageRangeStatus.Valid
            CalculationReportData(
                calculatorId = "trapezoidal_earthwork_volume",
                calculatorName = "Embankment & Trench Volume",
                projectInfo = projectInfo,
                fromChainage = valid?.fromFormatted,
                toChainage = valid?.toFormatted,
                stretchLengthLabel = ChainageRangeUtils.formatLengthWithUnit(el),
                lengthSourceLabel = ChainageRangeUtils.resolveLengthSourceLabel(embRange),
                inputs = listOf(
                    ReportField("Formation Width B", String.format(Locale.US, "%.2f m", b)),
                    ReportField("Avg Height / Depth H", String.format(Locale.US, "%.2f m", h)),
                    ReportField("Side Slope S", String.format(Locale.US, "%.1f : 1", s))
                ),
                primaryResultLabel = "Total Earthwork Volume",
                primaryResultValue = String.format(Locale.US, "%,.2f m³", earthworkVol),
                secondaryResultLabel = "Cross-Section Area",
                secondaryResultValue = String.format(Locale.US, "%.2f m²", crossSectionArea),
                results = listOf(
                    ReportField("Cross-Section Area", String.format(Locale.US, "%.2f m²", crossSectionArea)),
                    ReportField("Toe-to-Toe Base Width", String.format(Locale.US, "%.2f m", baseWidth)),
                    ReportField("Total Earthwork Volume", String.format(Locale.US, "%,.2f m³", earthworkVol))
                )
            )
        }

        ToolSectionCard(
            title = "Embankment & Trench Trapezoidal Volume",
            subtitle = "Compute cut/fill earthwork volume with side slope (H:V = S:1)",
            icon = Icons.Default.Landscape
        ) {
            ChainageRangeFields(
                fromChainage = embFromCh,
                toChainage = embToCh,
                onFromChainageChange = { embFromCh = it },
                onToChainageChange = { embToCh = it },
                status = embRange,
                testTagPrefix = "emb_vol"
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ToolTextField(
                    value = topWidth,
                    onValueChange = { topWidth = it },
                    label = "Formation Width B (m)",
                    modifier = Modifier.weight(1f)
                )
                ToolTextField(
                    value = avgHeight,
                    onValueChange = { avgHeight = it },
                    label = "Avg Height / Depth H (m)",
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ToolTextField(
                    value = sideSlope,
                    onValueChange = { sideSlope = it },
                    label = "Side Slope S (S:1)",
                    modifier = Modifier.weight(1f)
                )
                SyncedLengthTextField(
                    manualLength = embLength,
                    onManualLengthChange = { embLength = it },
                    chainageStatus = embRange,
                    manualLabel = "Stretch Length L (m)",
                    autoLabel = "Length L (m) · Auto",
                    testTag = "emb_vol_length_input",
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            ResultBox(
                onCopy = {
                    copyToolResult(
                        context,
                        String.format(
                            Locale.US,
                            "Earthwork Volume: %.2f m³ | Section Area: %.2f m² | Base Width: %.2f m",
                            earthworkVol,
                            crossSectionArea,
                            baseWidth
                        )
                    )
                },
                onShare = shareLauncher?.let { launcher ->
                    { launcher(CalculationReportRequest(buildEmbVolReport(), buildEmbVolReport)) }
                },
                shareContentDescription = "Share Embankment Volume Calculation",
                shareTestTag = "emb_vol_share_button"
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Cross-Section Area", color = ToolColors.textSecondary, fontSize = 11.sp)
                            Text(
                                String.format(Locale.US, "%.2f m²", crossSectionArea),
                                color = ToolColors.textPrimary,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 15.sp
                            )
                        }
                        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                            Text("Total Earthwork Volume", color = ToolColors.textSecondary, fontSize = 11.sp)
                            Text(
                                String.format(Locale.US, "%,.2f m³", earthworkVol),
                                color = ToolColors.accentGreen,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 18.sp
                            )
                        }
                    }
                    SmartFadeDivider()
                    Text(
                        String.format(Locale.US, "Toe-to-Toe Base Width: %.2f m", baseWidth),
                        color = ToolColors.textSecondary,
                        fontSize = 12.sp
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(84.dp))
    }
}

// ============================================================================
// 5. LEVEL CALCULATOR SCREEN (AUTO LEVEL HI / RL / DIP CHECK)
// ============================================================================
@Composable
fun LevelCalculatorScreen(context: Context) {
    val projectInfo = LocalCalculatorProjectInfo.current
    val shareLauncher = LocalCalculationShareLauncher.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Card 1: Auto-Level Height of Instrument (HI) & Reduced Level (RL)
        var bmRl by remember { mutableStateOf("100.000") }
        var backsight by remember { mutableStateOf("1.455") }
        var foresight by remember { mutableStateOf("1.120") }
        var designRl by remember { mutableStateOf("100.350") }

        val bm = bmRl.toDoubleOrNull() ?: 0.0
        val bs = backsight.toDoubleOrNull() ?: 0.0
        val fs = foresight.toDoubleOrNull() ?: 0.0
        val desRl = designRl.toDoubleOrNull() ?: 0.0

        val hi = bm + bs
        val actualRl = hi - fs
        val riseOrFall = bs - fs
        val cutOrFill = actualRl - desRl
        val requiredStaffReading = hi - desRl

        val buildLevelReport: () -> CalculationReportData = {
            val statusLabel = when {
                abs(cutOrFill) < 0.005 -> "EXACT LEVEL (0 mm)"
                cutOrFill > 0 -> String.format(Locale.US, "HIGH / CUT %+.0f mm", cutOrFill * 1000)
                else -> String.format(Locale.US, "LOW / FILL %.0f mm", cutOrFill * 1000)
            }
            CalculationReportData(
                calculatorId = "auto_level_rl",
                calculatorName = "Auto-Level HI & RL Calculator",
                projectInfo = projectInfo,
                inputs = listOf(
                    ReportField("Benchmark TBM RL", String.format(Locale.US, "%.3f m", bm)),
                    ReportField("Backsight BS", String.format(Locale.US, "%.3f m", bs)),
                    ReportField("IS / Foresight FS", String.format(Locale.US, "%.3f m", fs)),
                    ReportField("Design FRL", String.format(Locale.US, "%.3f m", desRl))
                ),
                primaryResultLabel = "Observed Actual RL",
                primaryResultValue = String.format(Locale.US, "%.3f m", actualRl),
                secondaryResultLabel = "Height of Instrument",
                secondaryResultValue = String.format(Locale.US, "%.3f m", hi),
                results = listOf(
                    ReportField("Target Staff for Design RL", String.format(Locale.US, "%.3f m", requiredStaffReading)),
                    ReportField("Level Check", statusLabel),
                    ReportField("Rise / Fall from TBM", String.format(Locale.US, "%+.3f m", riseOrFall))
                )
            )
        }

        ToolSectionCard(
            title = "Auto-Level HI & Reduced Level (RL) Calculator",
            subtitle = "Compute Height of Instrument, Actual RL, Cut/Fill & Target Staff Reading",
            icon = Icons.Default.Speed
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ToolTextField(
                    value = bmRl,
                    onValueChange = { bmRl = it },
                    label = "Benchmark TBM RL (m)",
                    modifier = Modifier.weight(1f)
                )
                ToolTextField(
                    value = backsight,
                    onValueChange = { backsight = it },
                    label = "Backsight BS (m)",
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ToolTextField(
                    value = foresight,
                    onValueChange = { foresight = it },
                    label = "IS / Foresight FS (m)",
                    modifier = Modifier.weight(1f)
                )
                ToolTextField(
                    value = designRl,
                    onValueChange = { designRl = it },
                    label = "Design FRL / Top RL (m)",
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            ResultBox(
                onCopy = {
                    copyToolResult(
                        context,
                        String.format(
                            Locale.US,
                            "HI: %.3f m | Actual RL: %.3f m | Required Staff for Design RL: %.3f m | Diff: %+.3f m",
                            hi,
                            actualRl,
                            requiredStaffReading,
                            cutOrFill
                        )
                    )
                },
                onShare = shareLauncher?.let { launcher ->
                    { launcher(CalculationReportRequest(buildLevelReport(), buildLevelReport)) }
                },
                shareContentDescription = "Share Auto-Level Calculation",
                shareTestTag = "level_share_button"
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Height of Instrument (HI)", color = ToolColors.textSecondary, fontSize = 11.sp)
                            Text(
                                String.format(Locale.US, "%.3f m", hi),
                                color = ToolColors.accentBlue,
                                fontWeight = FontWeight.Bold,
                                fontSize = 17.sp
                            )
                        }
                        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                            Text("Observed Actual RL", color = ToolColors.textSecondary, fontSize = 11.sp)
                            Text(
                                String.format(Locale.US, "%.3f m", actualRl),
                                color = ToolColors.accentGreen,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 17.sp
                            )
                        }
                    }
                    SmartFadeDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Target Staff for Design RL", color = ToolColors.textSecondary, fontSize = 11.sp)
                            Text(
                                String.format(Locale.US, "%.3f m", requiredStaffReading),
                                color = ToolColors.textPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                        }
                        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                            Text("Level Check (Actual - Design)", color = ToolColors.textSecondary, fontSize = 11.sp)
                            val statusLabel = when {
                                abs(cutOrFill) < 0.005 -> "EXACT LEVEL (0 mm)"
                                cutOrFill > 0 -> String.format(Locale.US, "HIGH / CUT %+.0f mm", cutOrFill * 1000)
                                else -> String.format(Locale.US, "LOW / FILL %.0f mm", cutOrFill * 1000)
                            }
                            Text(
                                statusLabel,
                                color = if (abs(cutOrFill) <= 0.010) ToolColors.accentGreen else ToolColors.accentOrange,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                        }
                    }
                    Text(
                        String.format(
                            Locale.US,
                            "Rise / Fall from TBM: %+.3f m (%s)",
                            riseOrFall,
                            if (riseOrFall >= 0) "Rise" else "Fall"
                        ),
                        color = ToolColors.textSecondary,
                        fontSize = 12.sp
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(84.dp))
    }
}

// ============================================================================
// 6. CURVE CALCULATOR SCREEN (HORIZONTAL CURVE & SUPERELEVATION)
// ============================================================================
@Composable
fun CurveCalculatorScreen(context: Context) {
    val projectInfo = LocalCalculatorProjectInfo.current
    val shareLauncher = LocalCalculationShareLauncher.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        var radiusR by remember { mutableStateOf("360") }
        var deflectionDeg by remember { mutableStateOf("42.5") }
        var designSpeedKmph by remember { mutableStateOf("80") }
        var carriagewayWidth by remember { mutableStateOf("7.0") }

        val r = radiusR.toDoubleOrNull() ?: 1.0
        val deltaDeg = deflectionDeg.toDoubleOrNull() ?: 0.0
        val deltaRad = Math.toRadians(deltaDeg)
        val v = designSpeedKmph.toDoubleOrNull() ?: 0.0
        val b = carriagewayWidth.toDoubleOrNull() ?: 7.0

        val tangentLength = if (r > 0) r * tan(deltaRad / 2.0) else 0.0
        val curveLength = if (r > 0) Math.PI * r * deltaDeg / 180.0 else 0.0
        val longChord = if (r > 0) 2.0 * r * sin(deltaRad / 2.0) else 0.0
        val externalDist = if (r > 0) r * (1.0 / cos(deltaRad / 2.0) - 1.0) else 0.0
        val midOrdinate = if (r > 0) r * (1.0 - cos(deltaRad / 2.0)) else 0.0

        val calcE = if (r > 0) (v * v) / (225.0 * r) else 0.0
        val designE = calcE.coerceAtMost(0.07)
        val outerEdgeLiftM = designE * b

        val buildCurveReport: () -> CalculationReportData = {
            CalculationReportData(
                calculatorId = "horizontal_curve",
                calculatorName = "Horizontal Curve Calculator",
                morthClause = "IRC:73 • Circular Curve Elements",
                projectInfo = projectInfo,
                inputs = listOf(
                    ReportField("Curve Radius R", String.format(Locale.US, "%.1f m", r)),
                    ReportField("Deflection Angle Δ", String.format(Locale.US, "%.2f°", deltaDeg)),
                    ReportField("Design Speed V", String.format(Locale.US, "%.0f km/h", v)),
                    ReportField("Pavement Width B", String.format(Locale.US, "%.2f m", b))
                ),
                primaryResultLabel = "Curve Length (L)",
                primaryResultValue = String.format(Locale.US, "%.2f m", curveLength),
                secondaryResultLabel = "Tangent Length (T)",
                secondaryResultValue = String.format(Locale.US, "%.2f m", tangentLength),
                results = listOf(
                    ReportField("Long Chord (C)", String.format(Locale.US, "%.2f m", longChord)),
                    ReportField("Apex Distance (E)", String.format(Locale.US, "%.2f m", externalDist)),
                    ReportField("Mid-Ordinate (M)", String.format(Locale.US, "%.2f m", midOrdinate)),
                    ReportField("IRC Superelevation (e)", String.format(Locale.US, "%.2f%%", designE * 100.0)),
                    ReportField("Outer Edge Raise", String.format(Locale.US, "+%.3f m (%.0f mm)", outerEdgeLiftM, outerEdgeLiftM * 1000.0))
                )
            )
        }

        ToolSectionCard(
            title = "Horizontal Circular Curve & Superelevation",
            subtitle = "Compute curve elements (T, L, C, E, M) & IRC superelevation",
            icon = Icons.Default.TurnRight
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ToolTextField(
                    value = radiusR,
                    onValueChange = { radiusR = it },
                    label = "Curve Radius R (m)",
                    modifier = Modifier.weight(1f)
                )
                ToolTextField(
                    value = deflectionDeg,
                    onValueChange = { deflectionDeg = it },
                    label = "Deflection Angle Δ (°)",
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ToolTextField(
                    value = designSpeedKmph,
                    onValueChange = { designSpeedKmph = it },
                    label = "Design Speed V (km/h)",
                    modifier = Modifier.weight(1f)
                )
                ToolTextField(
                    value = carriagewayWidth,
                    onValueChange = { carriagewayWidth = it },
                    label = "Pavement Width B (m)",
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            ResultBox(
                onCopy = {
                    copyToolResult(
                        context,
                        String.format(
                            Locale.US,
                            "Curve R=%.1fm, Δ=%.2f° -> Tangent T=%.2fm, Length L=%.2fm, Chord C=%.2fm, Apex E=%.2fm, Mid-Ord M=%.2fm, Superelevation e=%.2f%%",
                            r,
                            deltaDeg,
                            tangentLength,
                            curveLength,
                            longChord,
                            externalDist,
                            midOrdinate,
                            designE * 100.0
                        )
                    )
                },
                onShare = shareLauncher?.let { launcher ->
                    { launcher(CalculationReportRequest(buildCurveReport(), buildCurveReport)) }
                },
                shareContentDescription = "Share Curve Calculation",
                shareTestTag = "curve_share_button"
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Curve Length (L)", color = ToolColors.textSecondary, fontSize = 11.sp)
                            Text(
                                String.format(Locale.US, "%.2f m", curveLength),
                                color = ToolColors.accentBlue,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                        }
                        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                            Text("Tangent Length (T)", color = ToolColors.textSecondary, fontSize = 11.sp)
                            Text(
                                String.format(Locale.US, "%.2f m", tangentLength),
                                color = ToolColors.accentGreen,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            )
                        }
                    }
                    SmartFadeDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            String.format(Locale.US, "Long Chord: %.2f m", longChord),
                            color = ToolColors.textPrimary,
                            fontSize = 12.sp
                        )
                        Text(
                            String.format(Locale.US, "Apex (E): %.2f m", externalDist),
                            color = ToolColors.textPrimary,
                            fontSize = 12.sp
                        )
                        Text(
                            String.format(Locale.US, "Mid-Ord (M): %.2f m", midOrdinate),
                            color = ToolColors.textPrimary,
                            fontSize = 12.sp
                        )
                    }
                    SmartFadeDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("IRC Superelevation (e)", color = ToolColors.textSecondary, fontSize = 11.sp)
                            Text(
                                String.format(Locale.US, "%.2f%% (Max 7%%)", designE * 100.0),
                                color = ToolColors.accentOrange,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                        }
                        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                            Text("Outer Edge Raise", color = ToolColors.textSecondary, fontSize = 11.sp)
                            Text(
                                String.format(Locale.US, "+%.3f m (%.0f mm)", outerEdgeLiftM, outerEdgeLiftM * 1000.0),
                                color = ToolColors.textPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(84.dp))
    }
}

// ============================================================================
// 7. STEEL CALCULATOR SCREEN (REBAR WEIGHT & BBS)
// ============================================================================
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SteelCalculatorScreen(context: Context) {
    val projectInfo = LocalCalculatorProjectInfo.current
    val shareLauncher = LocalCalculationShareLauncher.current

    val standardDiameters = listOf(8, 10, 12, 16, 20, 25, 32)
    var selectedDia by remember { mutableStateOf(16) }
    var barLengthM by remember { mutableStateOf("12.0") }
    var numBars by remember { mutableStateOf("45") }

    val d = selectedDia.toDouble()
    val unitWeightKgM = (d * d) / 162.2
    val len = barLengthM.toDoubleOrNull() ?: 0.0
    val count = numBars.toDoubleOrNull() ?: 0.0
    val singleBarWeight = unitWeightKgM * len
    val totalWeightKg = singleBarWeight * count
    val totalWeightMt = totalWeightKg / 1000.0

    val buildSteelReport: () -> CalculationReportData = {
        CalculationReportData(
            calculatorId = "steel_bbs",
            calculatorName = "Steel Weight Calculator (BBS)",
            morthClause = "IS:1786 • D² / 162.2 Formula",
            projectInfo = projectInfo,
            inputs = listOf(
                ReportField("Bar Diameter", "$selectedDia mm"),
                ReportField("Cut Length / Bar", String.format(Locale.US, "%.2f m", len)),
                ReportField("No. of Bars", String.format(Locale.US, "%.0f Nos", count))
            ),
            primaryResultLabel = "Total Steel Weight",
            primaryResultValue = String.format(Locale.US, "%,.2f kg", totalWeightKg),
            secondaryResultLabel = "Metric Tonnes",
            secondaryResultValue = String.format(Locale.US, "%.3f MT", totalWeightMt),
            results = listOf(
                ReportField("Unit Weight", String.format(Locale.US, "%.3f kg/m", unitWeightKgM)),
                ReportField("Weight per Bar", String.format(Locale.US, "%.2f kg", singleBarWeight)),
                ReportField("Total Cut Length", String.format(Locale.US, "%.1f m", len * count))
            )
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ToolSectionCard(
            title = "Reinforcement Steel Weight Calculator (BBS)",
            subtitle = "IS 1786 Rebar Weight using D² / 162.2 kg/m formula",
            icon = Icons.Default.Architecture
        ) {
            Text(
                "Select Bar Diameter (mm)",
                color = ToolColors.textSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(modifier = Modifier.height(6.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                standardDiameters.forEach { dia ->
                    ToolChoiceChip(
                        selected = selectedDia == dia,
                        label = "${dia} mm",
                        onClick = { selectedDia = dia }
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ToolTextField(
                    value = barLengthM,
                    onValueChange = { barLengthM = it },
                    label = "Cut Length per Bar (m)",
                    modifier = Modifier.weight(1f)
                )
                ToolTextField(
                    value = numBars,
                    onValueChange = { numBars = it },
                    label = "Total No. of Bars",
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            ResultBox(
                onCopy = {
                    copyToolResult(
                        context,
                        String.format(
                            Locale.US,
                            "Rebar %dmm: %.0f Nos × %.2fm = %.2f kg (%.3f MT) [Unit wt: %.3f kg/m]",
                            selectedDia,
                            count,
                            len,
                            totalWeightKg,
                            totalWeightMt,
                            unitWeightKgM
                        )
                    )
                },
                onShare = shareLauncher?.let { launcher ->
                    { launcher(CalculationReportRequest(buildSteelReport(), buildSteelReport)) }
                },
                shareContentDescription = "Share Steel Calculation",
                shareTestTag = "steel_share_button"
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Total Steel Weight (kg)", color = ToolColors.textSecondary, fontSize = 11.sp)
                            Text(
                                String.format(Locale.US, "%,.2f kg", totalWeightKg),
                                color = ToolColors.accentBlue,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 18.sp
                            )
                        }
                        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                            Text("Weight in Metric Tonnes", color = ToolColors.textSecondary, fontSize = 11.sp)
                            Text(
                                String.format(Locale.US, "%.3f MT", totalWeightMt),
                                color = ToolColors.accentGreen,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 18.sp
                            )
                        }
                    }
                    SmartFadeDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            String.format(Locale.US, "Unit Wt: %.3f kg/m", unitWeightKgM),
                            color = ToolColors.textPrimary,
                            fontSize = 12.sp
                        )
                        Text(
                            String.format(Locale.US, "Wt / Bar: %.2f kg", singleBarWeight),
                            color = ToolColors.textSecondary,
                            fontSize = 12.sp
                        )
                        Text(
                            String.format(Locale.US, "Total Len: %.1f m", len * count),
                            color = ToolColors.textPrimary,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(84.dp))
    }
}

// ============================================================================
// 8. CONCRETE CALCULATOR SCREEN (PQC / STRUCTURAL CONCRETE)
// ============================================================================
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConcreteCalculatorScreen(context: Context) {
    val projectInfo = LocalCalculatorProjectInfo.current
    val shareLauncher = LocalCalculationShareLauncher.current

    val grades = listOf(
        "M15 (1:2:4)" to Triple(1.0, 2.0, 4.0),
        "M20 (1:1.5:3)" to Triple(1.0, 1.5, 3.0),
        "M25 (1:1:2)" to Triple(1.0, 1.0, 2.0),
        "M30 Design" to Triple(1.0, 1.2, 2.4),
        "M40 PQC" to Triple(1.0, 1.1, 2.2)
    )
    var selectedGradeIdx by remember { mutableStateOf(4) } // Default M40 PQC
    var concFromCh by remember { mutableStateOf("") }
    var concToCh by remember { mutableStateOf("") }
    var concLen by remember { mutableStateOf("100") }
    var concWid by remember { mutableStateOf("9.0") }
    var concThickM by remember { mutableStateOf("0.30") }

    val concRange = ChainageRangeUtils.evaluateRange(concFromCh, concToCh)
    val l = ChainageRangeUtils.resolveEffectiveLength(concRange, concLen)
    val w = concWid.toDoubleOrNull() ?: 0.0
    val t = concThickM.toDoubleOrNull() ?: 0.0
    val wetVol = l * w * t
    val dryVol = wetVol * 1.54

    val ratio = grades[selectedGradeIdx].second
    val sumRatio = ratio.first + ratio.second + ratio.third
    val cementVol = (ratio.first / sumRatio) * dryVol
    val cementBags = cementVol / 0.0347
    val sandCum = (ratio.second / sumRatio) * dryVol
    val aggregateCum = (ratio.third / sumRatio) * dryVol
    val waterLiters = cementBags * 50.0 * 0.42

    val buildConcreteReport: () -> CalculationReportData = {
        val valid = concRange as? ChainageRangeStatus.Valid
        CalculationReportData(
            calculatorId = "concrete_pqc",
            calculatorName = "Concrete & PQC Mix Calculator",
            morthClause = grades[selectedGradeIdx].first,
            projectInfo = projectInfo,
            fromChainage = valid?.fromFormatted,
            toChainage = valid?.toFormatted,
            stretchLengthLabel = ChainageRangeUtils.formatLengthWithUnit(l),
            lengthSourceLabel = ChainageRangeUtils.resolveLengthSourceLabel(concRange),
            inputs = listOf(
                ReportField("Concrete Grade", grades[selectedGradeIdx].first),
                ReportField("Width", String.format(Locale.US, "%.2f m", w)),
                ReportField("Thickness / Depth", String.format(Locale.US, "%.2f m", t))
            ),
            primaryResultLabel = "Wet Concrete Volume",
            primaryResultValue = String.format(Locale.US, "%,.2f m³", wetVol),
            secondaryResultLabel = "Cement (50kg Bags)",
            secondaryResultValue = String.format(Locale.US, "%,.0f Bags", cementBags),
            results = listOf(
                ReportField("Dry Concrete Volume", String.format(Locale.US, "%,.2f m³", dryVol)),
                ReportField("Cement Weight", String.format(Locale.US, "%.2f MT", (cementBags * 50.0) / 1000.0)),
                ReportField("Fine Sand", String.format(Locale.US, "%.2f m³", sandCum)),
                ReportField("Coarse Aggregate", String.format(Locale.US, "%.2f m³", aggregateCum)),
                ReportField("Water (W/C 0.42)", String.format(Locale.US, "%,.0f L", waterLiters))
            )
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ToolSectionCard(
            title = "Concrete & PQC Mix Material Calculator",
            subtitle = "Compute Cement Bags, Fine Sand, Coarse Aggregate & Water",
            icon = Icons.Default.Foundation
        ) {
            Text(
                "Concrete Grade",
                color = ToolColors.textSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(modifier = Modifier.height(6.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                grades.forEachIndexed { idx, pair ->
                    ToolChoiceChip(
                        selected = selectedGradeIdx == idx,
                        label = pair.first,
                        onClick = { selectedGradeIdx = idx }
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            ChainageRangeFields(
                fromChainage = concFromCh,
                toChainage = concToCh,
                onFromChainageChange = { concFromCh = it },
                onToChainageChange = { concToCh = it },
                status = concRange,
                testTagPrefix = "concrete"
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SyncedLengthTextField(
                    manualLength = concLen,
                    onManualLengthChange = { concLen = it },
                    chainageStatus = concRange,
                    manualLabel = "Length (m)",
                    autoLabel = "Length (m) · Auto",
                    testTag = "concrete_length_input",
                    modifier = Modifier.weight(1f)
                )
                ToolTextField(
                    value = concWid,
                    onValueChange = { concWid = it },
                    label = "Width (m)",
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            ToolTextField(
                value = concThickM,
                onValueChange = { concThickM = it },
                label = "Thickness / Depth (m)",
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(10.dp))
            ResultBox(
                onCopy = {
                    copyToolResult(
                        context,
                        String.format(
                            Locale.US,
                            "Concrete (%s) Wet: %.2f m³ (Dry: %.2f m³) -> Cement: %.0f Bags (%.1f MT), Sand: %.2f m³, Aggregate: %.2f m³, Water: %.0f L",
                            grades[selectedGradeIdx].first,
                            wetVol,
                            dryVol,
                            cementBags,
                            (cementBags * 50.0) / 1000.0,
                            sandCum,
                            aggregateCum,
                            waterLiters
                        )
                    )
                },
                onShare = shareLauncher?.let { launcher ->
                    { launcher(CalculationReportRequest(buildConcreteReport(), buildConcreteReport)) }
                },
                shareContentDescription = "Share Concrete Calculation",
                shareTestTag = "concrete_share_button"
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Wet Concrete Volume", color = ToolColors.textSecondary, fontSize = 11.sp)
                            Text(
                                String.format(Locale.US, "%,.2f m³", wetVol),
                                color = ToolColors.accentBlue,
                                fontWeight = FontWeight.Bold,
                                fontSize = 17.sp
                            )
                        }
                        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                            Text("Cement Required (50kg)", color = ToolColors.textSecondary, fontSize = 11.sp)
                            Text(
                                String.format(Locale.US, "%,.0f Bags (%.1f MT)", cementBags, (cementBags * 50.0) / 1000.0),
                                color = ToolColors.accentGreen,
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 16.sp
                            )
                        }
                    }
                    SmartFadeDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Fine Sand", color = ToolColors.textSecondary, fontSize = 11.sp)
                            Text(
                                String.format(Locale.US, "%.2f m³", sandCum),
                                color = ToolColors.textPrimary,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp
                            )
                        }
                        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("Coarse Aggregate", color = ToolColors.textSecondary, fontSize = 11.sp)
                            Text(
                                String.format(Locale.US, "%.2f m³", aggregateCum),
                                color = ToolColors.textPrimary,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp
                            )
                        }
                        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                            Text("Water (W/C 0.42)", color = ToolColors.textSecondary, fontSize = 11.sp)
                            Text(
                                String.format(Locale.US, "%,.0f L", waterLiters),
                                color = ToolColors.accentBlue,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(84.dp))
    }
}

// ============================================================================
// 9. JOINT CALCULATOR SCREEN (PQC JOINTS, DOWEL BARS & TIE BARS)
// ============================================================================
@Composable
fun JointCalculatorScreen(context: Context) {
    val projectInfo = LocalCalculatorProjectInfo.current
    val shareLauncher = LocalCalculationShareLauncher.current

    var jointFromCh by remember { mutableStateOf("") }
    var jointToCh by remember { mutableStateOf("") }
    var stretchLengthM by remember { mutableStateOf("500") }
    var panelSpacingM by remember { mutableStateOf("4.5") }
    var pqcWidthM by remember { mutableStateOf("9.0") }
    var dowelSpacingMm by remember { mutableStateOf("300") }

    val jointRange = ChainageRangeUtils.evaluateRange(jointFromCh, jointToCh)
    val stretch = ChainageRangeUtils.resolveEffectiveLength(jointRange, stretchLengthM)
    val spacing = (panelSpacingM.toDoubleOrNull() ?: 4.5).coerceAtLeast(0.5)
    val width = pqcWidthM.toDoubleOrNull() ?: 0.0
    val dowelSpM = ((dowelSpacingMm.toDoubleOrNull() ?: 300.0) / 1000.0).coerceAtLeast(0.1)

    val numTransverseJoints = floor(stretch / spacing).toInt()
    val dowelsPerJoint = floor(width / dowelSpM).toInt() + 1
    val totalDowelBars = numTransverseJoints * dowelsPerJoint
    val totalDowelWeightKg = totalDowelBars * 0.5 * (32.0 * 32.0 / 162.2)

    val totalTieBars = floor(stretch / 0.60).toInt()
    val totalTieWeightKg = totalTieBars * 0.64 * (12.0 * 12.0 / 162.2)

    val totalJointRunningM = (numTransverseJoints * width) + stretch

    val buildJointReport: () -> CalculationReportData = {
        val valid = jointRange as? ChainageRangeStatus.Valid
        CalculationReportData(
            calculatorId = "pqc_joints",
            calculatorName = "PQC Joint, Dowel & Tie Bar",
            morthClause = "IRC:58 • Contraction & Longitudinal Joints",
            projectInfo = projectInfo,
            fromChainage = valid?.fromFormatted,
            toChainage = valid?.toFormatted,
            stretchLengthLabel = ChainageRangeUtils.formatLengthWithUnit(stretch),
            lengthSourceLabel = ChainageRangeUtils.resolveLengthSourceLabel(jointRange),
            inputs = listOf(
                ReportField("Joint Spacing", String.format(Locale.US, "%.2f m", spacing)),
                ReportField("Carriageway Width", String.format(Locale.US, "%.2f m", width)),
                ReportField("Dowel Spacing", "${dowelSpacingMm.ifBlank { "300" }} mm")
            ),
            primaryResultLabel = "Transverse Joints",
            primaryResultValue = "$numTransverseJoints Panels",
            secondaryResultLabel = "Dowel Bars (32mm)",
            secondaryResultValue = "$totalDowelBars Nos",
            results = listOf(
                ReportField("Dowel Bar Weight", String.format(Locale.US, "%,.1f kg", totalDowelWeightKg)),
                ReportField("Tie Bars (12mm)", String.format(Locale.US, "%,d Nos", totalTieBars)),
                ReportField("Tie Bar Weight", String.format(Locale.US, "%,.1f kg", totalTieWeightKg)),
                ReportField("Total Joint Cut Length", String.format(Locale.US, "%,.1f RM", totalJointRunningM))
            )
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ToolSectionCard(
            title = "PQC Pavement Joint, Dowel & Tie Bar Calculator",
            subtitle = "IRC:58 Contraction Joints, Dowel Bars (32mm) & Longitudinal Tie Bars (12mm)",
            icon = Icons.Default.GridOn
        ) {
            ChainageRangeFields(
                fromChainage = jointFromCh,
                toChainage = jointToCh,
                onFromChainageChange = { jointFromCh = it },
                onToChainageChange = { jointToCh = it },
                status = jointRange,
                testTagPrefix = "joint"
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SyncedLengthTextField(
                    manualLength = stretchLengthM,
                    onManualLengthChange = { stretchLengthM = it },
                    chainageStatus = jointRange,
                    manualLabel = "PQC Stretch Length (m)",
                    autoLabel = "Stretch Length (m) · Auto",
                    testTag = "joint_length_input",
                    modifier = Modifier.weight(1f)
                )
                ToolTextField(
                    value = panelSpacingM,
                    onValueChange = { panelSpacingM = it },
                    label = "Joint Spacing (m)",
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                ToolTextField(
                    value = pqcWidthM,
                    onValueChange = { pqcWidthM = it },
                    label = "Carriageway Width (m)",
                    modifier = Modifier.weight(1f)
                )
                ToolTextField(
                    value = dowelSpacingMm,
                    onValueChange = { dowelSpacingMm = it },
                    label = "Dowel Spacing (mm)",
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            ResultBox(
                onCopy = {
                    copyToolResult(
                        context,
                        String.format(
                            Locale.US,
                            "PQC Joints: %d Nos | Dowel Bars: %d Nos (%.1f kg) | Tie Bars: %d Nos (%.1f kg) | Joint Groove Length: %.1f RM",
                            numTransverseJoints,
                            totalDowelBars,
                            totalDowelWeightKg,
                            totalTieBars,
                            totalTieWeightKg,
                            totalJointRunningM
                        )
                    )
                },
                onShare = shareLauncher?.let { launcher ->
                    { launcher(CalculationReportRequest(buildJointReport(), buildJointReport)) }
                },
                shareContentDescription = "Share Joint Calculation",
                shareTestTag = "joint_share_button"
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Transverse Joints", color = ToolColors.textSecondary, fontSize = 11.sp)
                            Text(
                                "$numTransverseJoints Panels",
                                color = ToolColors.accentBlue,
                                fontWeight = FontWeight.Bold,
                                fontSize = 17.sp
                            )
                        }
                        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                            Text("Total Dowel Bars (32mm)", color = ToolColors.textSecondary, fontSize = 11.sp)
                            Text(
                                String.format(Locale.US, "%,d Nos (%.1f kg)", totalDowelBars, totalDowelWeightKg),
                                color = ToolColors.accentGreen,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp
                            )
                        }
                    }
                    SmartFadeDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Tie Bars (12mm @ 600c/c)", color = ToolColors.textSecondary, fontSize = 11.sp)
                            Text(
                                String.format(Locale.US, "%,d Nos (%.1f kg)", totalTieBars, totalTieWeightKg),
                                color = ToolColors.textPrimary,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp
                            )
                        }
                        Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                            Text("Total Joint Cut Length", color = ToolColors.textSecondary, fontSize = 11.sp)
                            Text(
                                String.format(Locale.US, "%,.1f RM", totalJointRunningM),
                                color = ToolColors.accentOrange,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(84.dp))
    }
}

// ============================================================================
// 10. UNIT CONVERTER SCREEN (DEDICATED & FIXED FLOWROW CHIPS)
// ============================================================================
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UnitConverterScreen(context: Context) {
    val projectInfo = LocalCalculatorProjectInfo.current
    val shareLauncher = LocalCalculationShareLauncher.current

    val categories = listOf("Length", "Area", "Volume", "Mass")
    var selectedCategory by remember { mutableStateOf("Length") }
    var inputVal by remember { mutableStateOf("100") }

    val unitsByCategory = mapOf(
        "Length" to listOf("Meters", "Kilometers", "Feet", "Inches", "Millimeters"),
        "Area" to listOf("Sq. Meters", "Hectares", "Sq. Yards", "Sq. Feet", "Acres"),
        "Volume" to listOf("Cubic Meters", "Cubic Feet", "Liters", "Brass"),
        "Mass" to listOf("Metric Tonnes", "Kilograms", "Quintals", "Pounds")
    )

    val currentUnits = unitsByCategory[selectedCategory] ?: emptyList()
    var selectedUnit by remember(selectedCategory) { mutableStateOf(currentUnits.first()) }
    val numVal = inputVal.toDoubleOrNull() ?: 0.0

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ToolSectionCard(
            title = "Civil & Highway Unit Converter",
            subtitle = "Convert length, area, volume and mass instantly",
            icon = Icons.Default.Calculate
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                categories.forEach { cat ->
                    ToolChoiceChip(
                        selected = selectedCategory == cat,
                        label = cat,
                        onClick = { selectedCategory = cat },
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            ToolTextField(
                value = inputVal,
                onValueChange = { inputVal = it },
                label = "Input Value ($selectedUnit)",
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                "Source Unit",
                color = ToolColors.textSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(modifier = Modifier.height(6.dp))

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                currentUnits.forEach { unit ->
                    ToolChoiceChip(
                        selected = selectedUnit == unit,
                        label = unit,
                        onClick = { selectedUnit = unit }
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            val results: List<Pair<String, String>> = when (selectedCategory) {
                "Length" -> {
                    val meters = when (selectedUnit) {
                        "Meters" -> numVal
                        "Kilometers" -> numVal * 1000.0
                        "Feet" -> numVal * 0.3048
                        "Inches" -> numVal * 0.0254
                        "Millimeters" -> numVal / 1000.0
                        else -> numVal
                    }
                    listOf(
                        "Meters (m)" to String.format(Locale.US, "%,.3f m", meters),
                        "Kilometers (km)" to String.format(Locale.US, "%,.4f km", meters / 1000.0),
                        "Feet (ft)" to String.format(Locale.US, "%,.2f ft", meters * 3.28084),
                        "Inches (in)" to String.format(Locale.US, "%,.1f in", meters * 39.3701),
                        "Millimeters (mm)" to String.format(Locale.US, "%,.0f mm", meters * 1000.0)
                    )
                }
                "Area" -> {
                    val sqm = when (selectedUnit) {
                        "Sq. Meters" -> numVal
                        "Hectares" -> numVal * 10000.0
                        "Sq. Yards" -> numVal / 1.19599
                        "Sq. Feet" -> numVal / 10.7639
                        "Acres" -> numVal * 4046.86
                        else -> numVal
                    }
                    listOf(
                        "Sq. Meters (m²)" to String.format(Locale.US, "%,.2f m²", sqm),
                        "Hectares (ha)" to String.format(Locale.US, "%,.4f ha", sqm / 10000.0),
                        "Sq. Yards (sq.yd)" to String.format(Locale.US, "%,.2f sq.yd", sqm * 1.19599),
                        "Sq. Feet (sq.ft)" to String.format(Locale.US, "%,.2f sq.ft", sqm * 10.7639),
                        "Acres" to String.format(Locale.US, "%,.4f ac", sqm / 4046.86)
                    )
                }
                "Volume" -> {
                    val cum = when (selectedUnit) {
                        "Cubic Meters" -> numVal
                        "Cubic Feet" -> numVal / 35.3147
                        "Liters" -> numVal / 1000.0
                        "Brass" -> numVal * 2.83168
                        else -> numVal
                    }
                    listOf(
                        "Cubic Meters (m³)" to String.format(Locale.US, "%,.3f m³", cum),
                        "Cubic Feet (cft)" to String.format(Locale.US, "%,.2f cft", cum * 35.3147),
                        "Liters (L)" to String.format(Locale.US, "%,.1f L", cum * 1000.0),
                        "Brass (100 cft)" to String.format(Locale.US, "%,.3f Brass", cum / 2.83168)
                    )
                }
                else -> {
                    val kg = when (selectedUnit) {
                        "Metric Tonnes" -> numVal * 1000.0
                        "Kilograms" -> numVal
                        "Quintals" -> numVal * 100.0
                        "Pounds" -> numVal * 0.453592
                        else -> numVal
                    }
                    listOf(
                        "Metric Tonnes (MT)" to String.format(Locale.US, "%,.3f MT", kg / 1000.0),
                        "Kilograms (kg)" to String.format(Locale.US, "%,.2f kg", kg),
                        "Quintals (q)" to String.format(Locale.US, "%,.2f q", kg / 100.0),
                        "Pounds (lb)" to String.format(Locale.US, "%,.1f lb", kg * 2.20462)
                    )
                }
            }

            val buildUnitReport: () -> CalculationReportData = {
                CalculationReportData(
                    calculatorId = "unit_converter_${selectedCategory.lowercase(Locale.US)}",
                    calculatorName = "Unit Converter ($selectedCategory)",
                    projectInfo = projectInfo,
                    inputs = listOf(
                        ReportField("Input Value", "$inputVal $selectedUnit")
                    ),
                    primaryResultLabel = results.firstOrNull()?.first,
                    primaryResultValue = results.firstOrNull()?.second,
                    results = results.map { ReportField(it.first, it.second) }
                )
            }

            ResultBox(
                onCopy = {
                    copyToolResult(
                        context,
                        results.joinToString(" | ") { "${it.first}: ${it.second}" }
                    )
                },
                onShare = shareLauncher?.let { launcher ->
                    { launcher(CalculationReportRequest(buildUnitReport(), buildUnitReport)) }
                },
                shareContentDescription = "Share Unit Conversion",
                shareTestTag = "unit_conv_share_button"
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    results.forEachIndexed { index, (label, value) ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                label,
                                color = ToolColors.textSecondary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                "= $value",
                                color = ToolColors.textPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        if (index < results.lastIndex) {
                            SmartFadeDivider()
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(84.dp))
    }
}

// ============================================================================
// SHARED UI CHIP & CLIPBOARD HELPER FOR TOOLS
// ============================================================================
@Composable
fun ToolChoiceChip(
    selected: Boolean,
    label: String = "",
    text: String = label,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val displayLabel = if (text.isNotBlank()) text else label
    val c = CtecsTheme.colors
    val containerColor = if (selected) c.accent.copy(alpha = if (c.isDark) 0.22f else 0.14f) else c.secondarySurface
    val textColor = if (selected) c.accent else c.textPrimary

    Surface(
        modifier = modifier
            .heightIn(min = 38.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable { onClick() },
        shape = RoundedCornerShape(10.dp),
        color = containerColor
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = displayLabel,
                color = textColor,
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

internal fun copyToolResult(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = ClipData.newPlainText("Highway Tool Result", text)
    clipboard.setPrimaryClip(clip)
    Toast.makeText(context, "Copied to clipboard", Toast.LENGTH_SHORT).show()
}
