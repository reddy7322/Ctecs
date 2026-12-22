package com.example.ui.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.ctecsBorderlessInputColors
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToLong

sealed class ChainageRangeStatus {
    data object Empty : ChainageRangeStatus()

    data class Partial(val message: String) : ChainageRangeStatus()

    data class Invalid(
        val message: String,
        val fromError: Boolean = false,
        val toError: Boolean = false
    ) : ChainageRangeStatus()

    data class Reversed(
        val fromFormatted: String,
        val toFormatted: String,
        val fromMeters: Double,
        val toMeters: Double
    ) : ChainageRangeStatus() {
        val message: String =
            "To Chainage ($toFormatted) is lower than From Chainage ($fromFormatted). Stretch length is not calculated."
    }

    data class Valid(
        val fromFormatted: String,
        val toFormatted: String,
        val fromMeters: Double,
        val toMeters: Double,
        val lengthMeters: Double
    ) : ChainageRangeStatus()
}

object ChainageRangeUtils {

    private val STRICT_KM_METERS_REGEX = Regex("""^(\d+)\+(\d+(?:\.\d+)?)$""")
    private val STRICT_NUMERIC_METERS_REGEX = Regex("""^\d+(?:\.\d+)?$""")

    /**
     * Allows digits, '+', '.', and '-' while typing so negative entries surface a clear
     * validation message instead of silently stripping '-' and altering user intent.
     */
    fun sanitizeTyping(input: String): String {
        val filtered = input.filter { it.isDigit() || it == '+' || it == '.' || it == '-' || it == ' ' }
        val trimmedLeading = filtered.trimStart()
        val firstPlus = trimmedLeading.indexOf('+')
        return if (firstPlus != -1) {
            val before = trimmedLeading.substring(0, firstPlus + 1)
            val after = trimmedLeading.substring(firstPlus + 1).replace("+", "")
            before + after
        } else {
            trimmedLeading
        }
    }

    /**
     * Strictly parses a single highway chainage into numerical metres.
     * Supports "0+000", "1+250", "25+500", "142+100", "200+000", optional decimals, and plain metres.
     * Rejects negative values, non-numeric text, malformed '+' tokens, and metre portions >= 1000.
     */
    fun parseStrictMeters(raw: String): Result<Double> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("Enter a chainage value."))
        }
        if (trimmed.startsWith("-") || trimmed.contains("-")) {
            return Result.failure(IllegalArgumentException("Chainage cannot be negative."))
        }
        if (trimmed.contains("+")) {
            val match = STRICT_KM_METERS_REGEX.matchEntire(trimmed)
                ?: return Result.failure(IllegalArgumentException("Use KM+METRES format (e.g. 142+100)."))
            val km = match.groupValues[1].toDoubleOrNull()
                ?: return Result.failure(IllegalArgumentException("Invalid kilometres value."))
            val m = match.groupValues[2].toDoubleOrNull()
                ?: return Result.failure(IllegalArgumentException("Invalid metres value."))
            if (!km.isFinite() || !m.isFinite() || km < 0.0 || m < 0.0) {
                return Result.failure(IllegalArgumentException("Chainage cannot be negative."))
            }
            if (m >= 1000.0) {
                return Result.failure(IllegalArgumentException("Metres must be between 000 and 999."))
            }
            val total = km * 1000.0 + m
            return Result.success(total)
        }
        if (!STRICT_NUMERIC_METERS_REGEX.matches(trimmed)) {
            return Result.failure(IllegalArgumentException("Use KM+METRES format (e.g. 142+100)."))
        }
        val meters = trimmed.toDoubleOrNull()
            ?: return Result.failure(IllegalArgumentException("Invalid chainage number."))
        if (!meters.isFinite() || meters < 0.0) {
            return Result.failure(IllegalArgumentException("Chainage cannot be negative."))
        }
        return Result.success(meters)
    }

    /**
     * Formats non-negative numerical metres into standard zero-padded "KM+METRES" format.
     * Example: 142100.0 -> "142+100", 500.0 -> "0+500", 142100.5 -> "142+100.5".
     */
    fun formatMeters(meters: Double): String {
        val safe = meters.coerceAtLeast(0.0)
        val roundedTwo = (safe * 100.0).roundToLong() / 100.0
        val km = floor(roundedTwo / 1000.0).toLong()
        val rem = roundedTwo - km * 1000.0
        val isWhole = abs(rem - rem.roundToLong().toDouble()) < 0.005
        return if (isWhole) {
            var wholeRem = rem.roundToLong()
            var wholeKm = km
            if (wholeRem >= 1000L) {
                wholeKm += 1L
                wholeRem -= 1000L
            }
            String.format(Locale.US, "%d+%03d", wholeKm, wholeRem)
        } else {
            val wholePart = floor(rem).toLong()
            val fracPart = String.format(Locale.US, "%.2f", rem - wholePart)
                .removePrefix("0")
                .trimEnd('0')
            String.format(Locale.US, "%d+%03d%s", km, wholePart, fracPart)
        }
    }

    /**
     * Formats a valid input string to standard zero-padded KM+METRES on blur/done.
     * Leaves invalid/negative input untouched so validation errors remain visible.
     */
    fun formatOnComplete(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val parsed = parseStrictMeters(trimmed).getOrNull() ?: return trimmed
        return formatMeters(parsed)
    }

    fun formatLengthNumber(meters: Double): String {
        val safe = meters.coerceAtLeast(0.0)
        return if (abs(safe - safe.roundToLong().toDouble()) < 0.005) {
            safe.roundToLong().toString()
        } else {
            String.format(Locale.US, "%.2f", safe).trimEnd('0').trimEnd('.')
        }
    }

    fun formatLengthWithUnit(meters: Double): String = "${formatLengthNumber(meters)} m"

    /**
     * Validates a From / To chainage pair.
     * - Both empty -> [ChainageRangeStatus.Empty] (manual length fallback)
     * - Only one entered -> [ChainageRangeStatus.Partial] (or [ChainageRangeStatus.Invalid] if malformed)
     * - To < From -> [ChainageRangeStatus.Reversed] (never calculates negative length)
     * - To >= From -> [ChainageRangeStatus.Valid] with Stretch Length = To - From
     */
    fun evaluateRange(fromRaw: String, toRaw: String): ChainageRangeStatus {
        val fTrim = fromRaw.trim()
        val tTrim = toRaw.trim()
        if (fTrim.isEmpty() && tTrim.isEmpty()) return ChainageRangeStatus.Empty

        val fromRes = if (fTrim.isNotEmpty()) parseStrictMeters(fTrim) else null
        val toRes = if (tTrim.isNotEmpty()) parseStrictMeters(tTrim) else null

        if (fromRes != null && fromRes.isFailure) {
            val msg = fromRes.exceptionOrNull()?.message ?: "Invalid From Chainage."
            return ChainageRangeStatus.Invalid(
                message = "From: $msg",
                fromError = true,
                toError = toRes?.isFailure == true
            )
        }
        if (toRes != null && toRes.isFailure) {
            val msg = toRes.exceptionOrNull()?.message ?: "Invalid To Chainage."
            return ChainageRangeStatus.Invalid(
                message = "To: $msg",
                fromError = false,
                toError = true
            )
        }

        if (fromRes == null || toRes == null) {
            return ChainageRangeStatus.Partial(
                if (fromRes == null) "Enter From Chainage to auto-calculate length."
                else "Enter To Chainage to auto-calculate length."
            )
        }

        val fromM = fromRes.getOrThrow()
        val toM = toRes.getOrThrow()
        val fromFmt = formatMeters(fromM)
        val toFmt = formatMeters(toM)

        if (toM < fromM) {
            return ChainageRangeStatus.Reversed(
                fromFormatted = fromFmt,
                toFormatted = toFmt,
                fromMeters = fromM,
                toMeters = toM
            )
        }

        return ChainageRangeStatus.Valid(
            fromFormatted = fromFmt,
            toFormatted = toFmt,
            fromMeters = fromM,
            toMeters = toM,
            lengthMeters = toM - fromM
        )
    }

    /**
     * Resolves the effective stretch length in metres, falling back to manual length
     * whenever valid From/To chainage values are not supplied.
     */
    fun resolveEffectiveLength(status: ChainageRangeStatus, manualLengthRaw: String): Double {
        return when (status) {
            is ChainageRangeStatus.Valid -> status.lengthMeters
            else -> manualLengthRaw.toDoubleOrNull() ?: 0.0
        }
    }

    /**
     * Resolves the label shown in calculation report images ("From Chainage" vs "Manual Input").
     */
    fun resolveLengthSourceLabel(status: ChainageRangeStatus): String {
        return if (status is ChainageRangeStatus.Valid) "From Chainage" else "Manual"
    }
}

/**
 * Compact From / To Chainage input pair with automatic validation, KM+METRES padding,
 * non-negative stretch-length feedback, explicit user-confirmed Swap, and Clear action.
 * Never auto-reverses chainages and never overwrites the calculator's manual length state.
 */
@Composable
fun ChainageRangeFields(
    fromChainage: String,
    toChainage: String,
    onFromChainageChange: (String) -> Unit,
    onToChainageChange: (String) -> Unit,
    status: ChainageRangeStatus,
    modifier: Modifier = Modifier,
    fromLabel: String = "From Chainage",
    toLabel: String = "To Chainage",
    testTagPrefix: String = "calc",
    showStretchBadge: Boolean = true
) {
    val fromIsError = status is ChainageRangeStatus.Invalid && status.fromError
    val toIsError = (status is ChainageRangeStatus.Invalid && status.toError) ||
        status is ChainageRangeStatus.Reversed
    val hasAnyInput = fromChainage.isNotBlank() || toChainage.isNotBlank()

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            StrictChainageTextField(
                value = fromChainage,
                onValueChange = onFromChainageChange,
                label = fromLabel,
                placeholder = "142+100",
                isError = fromIsError,
                modifier = Modifier
                    .weight(1f)
                    .testTag("${testTagPrefix}_from_chainage")
            )
            StrictChainageTextField(
                value = toChainage,
                onValueChange = onToChainageChange,
                label = toLabel,
                placeholder = "142+600",
                isError = toIsError,
                modifier = Modifier
                    .weight(1f)
                    .testTag("${testTagPrefix}_to_chainage")
            )
        }

        if (hasAnyInput && showStretchBadge) {
            Spacer(modifier = Modifier.height(6.dp))
            when (status) {
                is ChainageRangeStatus.Valid -> {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = ToolColors.accentGreen.copy(alpha = 0.12f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("${testTagPrefix}_chainage_status_valid")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 10.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = "Valid Chainage Range",
                                    tint = ToolColors.accentGreen,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = "Stretch: ${ChainageRangeUtils.formatLengthWithUnit(status.lengthMeters)} (${status.fromFormatted} → ${status.toFormatted})",
                                    color = ToolColors.accentGreen,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(
                                onClick = {
                                    onFromChainageChange("")
                                    onToChainageChange("")
                                },
                                modifier = Modifier.testTag("${testTagPrefix}_chainage_clear")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Clear chainage range",
                                    tint = ToolColors.textSecondary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }

                is ChainageRangeStatus.Reversed -> {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = ToolColors.accentRed.copy(alpha = 0.12f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("${testTagPrefix}_chainage_status_reversed")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.WarningAmber,
                                    contentDescription = "Reversed Chainage Warning",
                                    tint = ToolColors.accentRed,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "To (${status.toFormatted}) must be ≥ From (${status.fromFormatted})",
                                    color = ToolColors.accentRed,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            TextButton(
                                onClick = {
                                    onFromChainageChange(status.toFormatted)
                                    onToChainageChange(status.fromFormatted)
                                },
                                modifier = Modifier.testTag("${testTagPrefix}_chainage_swap")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.SwapHoriz,
                                    contentDescription = null,
                                    tint = ToolColors.accentRed,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(3.dp))
                                Text(
                                    text = "Swap",
                                    color = ToolColors.accentRed,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                is ChainageRangeStatus.Invalid -> {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = ToolColors.accentRed.copy(alpha = 0.12f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("${testTagPrefix}_chainage_status_invalid")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ErrorOutline,
                                contentDescription = "Invalid Chainage",
                                tint = ToolColors.accentRed,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = status.message,
                                color = ToolColors.accentRed,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }

                is ChainageRangeStatus.Partial -> {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = ToolColors.accentOrange.copy(alpha = 0.12f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("${testTagPrefix}_chainage_status_partial")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.WarningAmber,
                                contentDescription = "Incomplete Chainage",
                                tint = ToolColors.accentOrange,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = status.message,
                                color = ToolColors.accentOrange,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }

                ChainageRangeStatus.Empty -> Unit
            }
        }
    }
}

@Composable
private fun StrictChainageTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    placeholder: String,
    isError: Boolean,
    modifier: Modifier = Modifier
) {
    val focusManager = LocalFocusManager.current
    var hadFocus by remember { mutableStateOf(false) }

    val applyFormatting = {
        if (value.isNotBlank()) {
            val formatted = ChainageRangeUtils.formatOnComplete(value)
            if (formatted != value) onValueChange(formatted)
        }
    }

    OutlinedTextField(
        value = value,
        onValueChange = { onValueChange(ChainageRangeUtils.sanitizeTyping(it)) },
        label = {
            Text(
                text = label,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        placeholder = {
            Text(
                text = placeholder,
                fontSize = 12.sp,
                color = ToolColors.textSecondary.copy(alpha = 0.55f)
            )
        },
        isError = isError,
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Ascii,
            imeAction = ImeAction.Done
        ),
        keyboardActions = KeyboardActions(
            onDone = {
                applyFormatting()
                focusManager.clearFocus()
            }
        ),
        modifier = modifier.onFocusChanged { focusState ->
            if (focusState.isFocused) {
                hadFocus = true
            } else if (hadFocus) {
                hadFocus = false
                applyFormatting()
            }
        },
        shape = RoundedCornerShape(12.dp),
        textStyle = LocalTextStyle.current.copy(
            color = ToolColors.textPrimary,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp
        ),
        colors = ctecsBorderlessInputColors(
            containerColor = ToolColors.cardBgElevated,
            accentColor = if (isError) ToolColors.accentRed else ToolColors.accentBlue
        )
    )
}

/**
 * Displays the Stretch Length field synced to valid From/To Chainage when supplied,
 * or editable as manual length fallback otherwise. Never silently overwrites manualLength.
 */
@Composable
fun SyncedLengthTextField(
    manualLength: String,
    onManualLengthChange: (String) -> Unit,
    chainageStatus: ChainageRangeStatus,
    manualLabel: String,
    modifier: Modifier = Modifier,
    autoLabel: String = "$manualLabel · Auto",
    testTag: String? = null
) {
    val isDerived = chainageStatus is ChainageRangeStatus.Valid
    val displayValue = if (isDerived) {
        ChainageRangeUtils.formatLengthNumber((chainageStatus as ChainageRangeStatus.Valid).lengthMeters)
    } else {
        manualLength
    }
    val appliedModifier = if (testTag != null) modifier.testTag(testTag) else modifier

    OutlinedTextField(
        value = displayValue,
        onValueChange = { if (!isDerived) onManualLengthChange(it) },
        readOnly = isDerived,
        label = {
            Text(
                text = if (isDerived) autoLabel else manualLabel,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Number,
            imeAction = ImeAction.Done
        ),
        modifier = appliedModifier,
        shape = RoundedCornerShape(12.dp),
        textStyle = LocalTextStyle.current.copy(
            color = if (isDerived) ToolColors.accentGreen else ToolColors.textPrimary,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp
        ),
        colors = ctecsBorderlessInputColors(
            containerColor = if (isDerived) {
                ToolColors.accentGreen.copy(alpha = 0.08f)
            } else {
                ToolColors.cardBgElevated
            },
            accentColor = if (isDerived) ToolColors.accentGreen else ToolColors.accentBlue
        )
    )
}
